package com.kyou.gtnhmelogisticsenhancement.tile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nonnull;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.kyou.gtnhmelogisticsenhancement.GTNHMELogisticsEnhancementMod;
import com.kyou.gtnhmelogisticsenhancement.binding.BindingToolNbt;
import com.kyou.gtnhmelogisticsenhancement.transfer.AETransferController;
import com.kyou.gtnhmelogisticsenhancement.transfer.RecoveryEvidence;
import com.kyou.gtnhmelogisticsenhancement.transfer.RouteGraph;
import com.kyou.gtnhmelogisticsenhancement.transfer.RoutingCycle;
import com.kyou.gtnhmelogisticsenhancement.transfer.TargetRegistry;
import com.kyou.gtnhmelogisticsenhancement.transfer.TransferInjectionGuard;
import com.kyou.gtnhmelogisticsenhancement.transfer.TransferTarget;

import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.events.MENetworkCellArrayUpdate;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.MachineSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.ICellContainer;
import appeng.api.storage.ICellHandler;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.util.AECableType;
import appeng.api.util.DimensionalCoord;
import appeng.helpers.IPriorityHost;
import appeng.me.GridAccessException;
import appeng.me.cache.GridStorageCache;
import appeng.me.storage.MEInventoryHandler;
import appeng.tile.TileEvent;
import appeng.tile.events.TileEventType;
import appeng.tile.grid.AENetworkInvTile;
import appeng.tile.inventory.AppEngInternalInventory;
import appeng.tile.inventory.InvOperation;
import appeng.util.Platform;

/** A single source-grid, 64-cell drive with bounded transfers to independent target grids. */
public class TileMETransferDrive extends AENetworkInvTile implements ICellContainer, IPriorityHost {

    private static final int[] ACCESSIBLE_SLOTS = new int[DriveSlotLayout.TOTAL_SLOTS];

    static {
        for (int slot = 0; slot < ACCESSIBLE_SLOTS.length; slot++) {
            ACCESSIBLE_SLOTS[slot] = slot;
        }
    }

    private final AppEngInternalInventory cells = new ProtectedCellInventory();
    private final int[] occupiedSlotsByGroup = new int[DriveSlotLayout.GROUP_COUNT];
    private final MEInventoryHandler<?>[] handlersBySlot = new MEInventoryHandler<?>[DriveSlotLayout.TOTAL_SLOTS];
    private final Map<IAEStackType<?>, List<IMEInventoryHandler>> cellsByType = new IdentityHashMap<>();
    private final BaseActionSource actionSource = new MachineSource(this);
    private final AETransferController transfer = new AETransferController(this);

    private AccessRestriction accessMode = AccessRestriction.READ_WRITE;
    private AccessRestriction pendingAccessMode;
    private boolean changingAccess;
    private final int[] storagePriorities = new int[DriveSlotLayout.GROUP_COUNT];
    private final Integer[] pendingStoragePriorities = new Integer[DriveSlotLayout.GROUP_COUNT];
    private boolean changingStoragePriority;
    private long storagePriorityRevision;
    private boolean handlersCached;
    private boolean buildingHandlers;
    private boolean ready;
    private boolean wasActive;
    private UUID bindingIdentity = UUID.randomUUID();
    private NBTBase quarantinedCells;
    private boolean loadingCells;

    public TileMETransferDrive() {
        this.getProxy()
            .setFlags(GridFlags.REQUIRE_CHANNEL);
    }

    @Override
    public void onReady() {
        this.getProxy()
            .setVisualRepresentation(new ItemStack(GTNHMELogisticsEnhancementMod.meTransferDrive));
        super.onReady();
        this.ready = true;
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.markDirty();
        }
        this.updateHandlers();
        this.updateNetworkAvailability();
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.transfer.topologyChanged();
        }
    }

    @MENetworkEventSubscribe
    public void channelsChanged(final MENetworkChannelsChanged event) {
        this.transfer.topologyChanged();
        this.updateNetworkAvailability();
    }

    @MENetworkEventSubscribe
    public void powerChanged(final MENetworkPowerStatusChange event) {
        this.transfer.topologyChanged();
        this.updateNetworkAvailability();
    }

    private void updateNetworkAvailability() {
        final boolean active = this.getProxy()
            .isActive();
        if (active != this.wasActive) {
            this.wasActive = active;
            this.postCellArrayUpdate();
        }
    }

    @TileEvent(TileEventType.TICK)
    public void tickTransfers() {
        if (this.ready && this.worldObj != null && !this.worldObj.isRemote && !this.isInvalid()) {
            this.applyPendingAccessMode();
            this.applyPendingStoragePriority();
            this.transfer.tick();
        }
    }

    @Override
    public void invalidate() {
        this.ready = false;
        this.transfer.suspend();
        super.invalidate();
    }

    @Override
    public void onChunkUnload() {
        this.ready = false;
        this.transfer.suspend();
        super.onChunkUnload();
    }

    @Override
    public AECableType getCableConnectionType(final ForgeDirection side) {
        return AECableType.SMART;
    }

    @Override
    public DimensionalCoord getLocation() {
        return new DimensionalCoord(this);
    }

    @Override
    public IInventory getInternalInventory() {
        return this.cells;
    }

    /** Physical slot occupancy for server-side transfer scheduling. */
    public boolean hasTransferCells(final int group) {
        return this.occupiedSlotsByGroup[group] != 0;
    }

    private void updateCellOccupancy(final int slot, final boolean occupied) {
        final int group = DriveSlotLayout.group(slot);
        final int bit = 1 << DriveSlotLayout.indexInGroup(slot);
        if (occupied) {
            this.occupiedSlotsByGroup[group] |= bit;
        } else {
            this.occupiedSlotsByGroup[group] &= ~bit;
        }
    }

    @Override
    public int getInventoryStackLimit() {
        return 1;
    }

    @Override
    public int[] getAccessibleSlotsBySide(final ForgeDirection side) {
        return ACCESSIBLE_SLOTS;
    }

    @Override
    public boolean isItemValidForSlot(final int slot, final ItemStack stack) {
        return !this.changingAccess && !this.changingStoragePriority
            && !this.hasTransferRecovery()
            && slot >= 0
            && slot < DriveSlotLayout.TOTAL_SLOTS
            && stack != null
            && AEApi.instance()
                .registries()
                .cell()
                .isCellHandled(stack);
    }

    @Override
    public void onChangeInventory(final IInventory inventory, final int slot, final InvOperation operation,
        final ItemStack removed, final ItemStack added) {
        if (this.loadingCells) {
            this.handlersCached = false;
            return;
        }

        if (slot < 0) {
            // AE's setter/decrement ends with markDirty(-1), after the new handlers may already be in the Grid.
            // A content/save notification must not detach our cache from those published handlers.
            this.saveChanges(null);
            return;
        }

        if (inventory == this.cells) {
            // AE reports deltas, which can both be null when it replaces a stack with an identical one.
            this.updateCellOccupancy(slot, inventory.getStackInSlot(slot) != null);
        }
        this.handlersCached = false;
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.markDirty();
        }
        if (!this.ready || this.worldObj == null || this.worldObj.isRemote) {
            return;
        }

        this.transfer.topologyChanged();
        this.updateHandlers();
        try {
            this.getProxy()
                .getGrid()
                .postEvent(new MENetworkCellArrayUpdate());
            if (this.getProxy()
                .isActive() && this.accessMode.hasPermission(AccessRestriction.READ)) {
                Platform.postChanges(
                    this.getProxy()
                        .getStorage(),
                    removed,
                    added,
                    this.actionSource);
            }
        } catch (final GridAccessException ignored) {
            // An unpowered or disconnected drive has no storage grid to notify.
        }
    }

    @TileEvent(TileEventType.WORLD_NBT_READ)
    public void readAccessMode(final NBTTagCompound data) {
        this.pendingAccessMode = null;
        if (data.hasKey("sourceAccessMode")) {
            try {
                final AccessRestriction stored = AccessRestriction.valueOf(data.getString("sourceAccessMode"));
                this.accessMode = stored == AccessRestriction.NO_ACCESS ? AccessRestriction.READ_WRITE : stored;
            } catch (final IllegalArgumentException ignored) {
                this.accessMode = AccessRestriction.READ_WRITE;
            }
        }
    }

    @TileEvent(TileEventType.WORLD_NBT_WRITE)
    public void writeAccessMode(final NBTTagCompound data) {
        data.setString(
            "sourceAccessMode",
            (this.pendingAccessMode == null ? this.accessMode : this.pendingAccessMode).name());
    }

    @TileEvent(TileEventType.WORLD_NBT_READ)
    public void readStoragePriority(final NBTTagCompound data) {
        Arrays.fill(this.pendingStoragePriorities, null);
        Arrays.fill(this.storagePriorities, 0);
        if (data.hasKey("storagePriorities")) {
            if (data.hasKey("storagePriorities", 11)) {
                final int[] stored = data.getIntArray("storagePriorities");
                if (stored.length == DriveSlotLayout.GROUP_COUNT) {
                    System.arraycopy(stored, 0, this.storagePriorities, 0, stored.length);
                }
            }
        } else if (data.hasKey("storagePriority", 3)) {
            // Legacy drives applied one priority to every cell. Preserve that order on upgrade.
            Arrays.fill(this.storagePriorities, data.getInteger("storagePriority"));
        }
    }

    @TileEvent(TileEventType.WORLD_NBT_WRITE)
    public void writeStoragePriority(final NBTTagCompound data) {
        final int[] stored = this.storagePriorities.clone();
        for (int group = 0; group < stored.length; group++) {
            if (this.pendingStoragePriorities[group] != null) {
                stored[group] = this.pendingStoragePriorities[group];
            }
        }
        data.setIntArray("storagePriorities", stored);
        data.removeTag("storagePriority");
    }

    @TileEvent(TileEventType.WORLD_NBT_READ)
    public void readTransferState(final NBTTagCompound data) {
        this.transfer.readFromNBT(data);
    }

    @TileEvent(TileEventType.WORLD_NBT_WRITE)
    public void writeTransferState(final NBTTagCompound data) {
        this.transfer.writeToNBT(data);
    }

    @TileEvent(TileEventType.WORLD_NBT_READ)
    public void readBindingIdentity(final NBTTagCompound data) {
        this.bindingIdentity = BindingToolNbt.readDeviceIdentity(data, this.bindingIdentity);
    }

    @TileEvent(TileEventType.WORLD_NBT_WRITE)
    public void writeBindingIdentity(final NBTTagCompound data) {
        BindingToolNbt.writeDeviceIdentity(data, this.bindingIdentity);
    }

    public UUID getBindingIdentity() {
        return this.bindingIdentity;
    }

    public boolean isTransferConfigurationLocked() {
        return this.changingAccess || this.pendingAccessMode != null
            || this.changingStoragePriority
            || this.hasPendingStoragePriorities()
            || this.transfer.isConfigurationLocked()
            || this.quarantinedCells != null;
    }

    /** Server-thread API for later binding/GUI code; no temporary player binding mechanism. */
    public UUID registerTransferTarget(final TransferTarget target) {
        this.requireServer();
        return this.transfer.registerTarget(target);
    }

    public List<TransferTarget> getTransferTargets() {
        return this.transfer.getTargets();
    }

    public void updateTransferTarget(final UUID id, final String name, final int priority) {
        this.requireServer();
        this.transfer.updateTarget(id, name, priority);
    }

    public void removeTransferTarget(final UUID id) {
        this.requireServer();
        this.transfer.removeTarget(id);
    }

    public void setTransferGroupRoute(final int group, final TargetRegistry.Route route) {
        this.requireServer();
        this.transfer.setRoute(group, route);
    }

    public TargetRegistry.Route getTransferGroupRoute(final int group) {
        return this.transfer.getRoute(group);
    }

    public int getTransferGroupFillPercent(final int group) {
        return this.transfer.getFillPercent(group);
    }

    public void setTransferGroupFillPercent(final int group, final int percent) {
        this.requireServer();
        this.transfer.setFillPercent(group, percent);
    }

    /** Status of the most recent cycle's resolution; it is not a persistent network identity. */
    public RoutingCycle.Status getTransferTargetStatus(final UUID id) {
        return this.transfer.getTargetStatus(id);
    }

    public AETransferController.CycleCheck checkTransferCycles() {
        this.requireServer();
        return this.transfer.checkTransferCycles();
    }

    public boolean wasTransferCycleDetected(final UUID id) {
        return this.transfer.wasCycleDetected(id);
    }

    public String getTransferGroupFailure(final int group) {
        return this.transfer.getGroupFailure(group);
    }

    public String getTransferTargetFailure(final int group, final UUID id) {
        return this.transfer.getTargetFailure(group, id);
    }

    public void resetTransferRoutingConfiguration() {
        this.requireServer();
        this.transfer.resetRoutingConfiguration();
    }

    public void setTransferPeriodSeconds(final int seconds) {
        this.setTransferPeriodSeconds(0, seconds);
    }

    public void setTransferPeriodSeconds(final int group, final int seconds) {
        this.requireServer();
        this.transfer.setPeriodSeconds(group, seconds);
    }

    public int getTransferPeriodSeconds() {
        return this.getTransferPeriodSeconds(0);
    }

    public int getTransferPeriodSeconds(final int group) {
        return this.transfer.getPeriodSeconds(group);
    }

    public String getTransferStatus() {
        return this.quarantinedCells != null ? "invalid_cell_inventory" : this.transfer.getStatus();
    }

    public boolean hasTransferRecovery() {
        return this.transfer.hasRecovery() || this.quarantinedCells != null;
    }

    public boolean hasCellInventoryQuarantine() {
        return this.quarantinedCells != null;
    }

    public RouteGraph.Device<IGrid> getTransferRoutingWitness(final IAEStackType<?> type) {
        return this.transfer.routingWitness(type);
    }

    public long getTransferConfigurationRevision() {
        return this.transfer.getConfigurationRevision() + this.storagePriorityRevision;
    }

    @Override
    @TileEvent(TileEventType.WORLD_NBT_READ)
    public void readFromNBT_AEBaseInvTile(final NBTTagCompound data) {
        final CellInventoryNbt.Loaded loaded = CellInventoryNbt.read(data, ItemStack::loadItemStackFromNBT);
        this.loadingCells = true;
        try {
            this.quarantinedCells = loaded.quarantine;
            for (int slot = 0; slot < loaded.cells.length; slot++) {
                this.cells.setInventorySlotContents(slot, loaded.cells[slot]);
                this.updateCellOccupancy(slot, loaded.cells[slot] != null);
            }
            this.handlersCached = false;
        } finally {
            this.loadingCells = false;
        }
    }

    @Override
    @TileEvent(TileEventType.WORLD_NBT_WRITE)
    public void writeToNBT_AEBaseInvTile(final NBTTagCompound data) {
        final ItemStack[] contents = new ItemStack[DriveSlotLayout.TOTAL_SLOTS];
        for (int slot = 0; slot < contents.length; slot++) {
            contents[slot] = this.cells.getStackInSlot(slot);
        }
        CellInventoryNbt.write(data, contents, this.quarantinedCells);
    }

    /** Bypasses only this drive's outer access mode, keeping the cell's own handler and permissions. */
    public IMEInventory<?> getNativeCellHandler(final int slot) {
        this.updateHandlers();
        final MEInventoryHandler<?> handler = this.handlersBySlot[slot];
        return handler == null ? null : handler.getInternal();
    }

    @Override
    public boolean canExtractItem(final int slot, final ItemStack stack, final int side) {
        return !this.changingAccess && !this.changingStoragePriority && !this.hasTransferRecovery();
    }

    @Override
    public void getDrops(final World world, final int x, final int y, final int z, final List<ItemStack> drops) {
        if (!this.hasTransferRecovery()) {
            super.getDrops(world, x, y, z, drops);
            return;
        }
        // A recovery device carries its installed cells and one transaction record together, exactly once.
        final ItemStack packed = new ItemStack(GTNHMELogisticsEnhancementMod.meTransferDrive);
        final NBTTagCompound state = new NBTTagCompound();
        this.writeToNBT(state);
        drops.add(RecoveryEvidence.pack(packed, state));
    }

    public void restoreRecoveryItem(final ItemStack stack) {
        if (!stack.hasTagCompound() || !stack.getTagCompound()
            .hasKey("metransferdriveRecovery")) {
            return;
        }
        this.requireServer();
        if (!this.cells.isEmpty() || this.hasTransferRecovery()) {
            throw new IllegalStateException("A recovery item may only initialize an empty device");
        }
        final NBTTagCompound state = RecoveryEvidence.packedState(
            stack.getTagCompound()
                .getTag("metransferdriveRecovery"));
        final boolean wasReady = this.ready;
        this.ready = false;
        try {
            this.readFromNBT_AEBaseInvTile(state);
            this.readAccessMode(state);
            this.readStoragePriority(state);
            this.readTransferState(state);
        } finally {
            this.ready = wasReady;
        }
        this.handlersCached = false;
        this.markDirty();
        if (wasReady) {
            this.updateHandlers();
            this.postCellArrayUpdate();
        }
        // The old proxy/node is deliberately not restored into a newly placed device.
        // Its binding identity is also not restored: tools pointing at the removed placement must expire.
    }

    private void requireServer() {
        if (this.worldObj != null && this.worldObj.isRemote) {
            throw new IllegalStateException("Transfer configuration must be changed on the server");
        }
    }

    public AccessRestriction getAccessMode() {
        return this.accessMode;
    }

    /** World requests commit at the next Tile Tick, outside native Monitor/ItemWatcher notification stacks. */
    public void setAccessMode(final AccessRestriction mode) {
        if (mode == null || mode == AccessRestriction.NO_ACCESS) {
            throw new IllegalArgumentException("Expected READ, WRITE or READ_WRITE");
        }
        if (this.worldObj != null && this.worldObj.isRemote) {
            return;
        }
        if (this.changingAccess || this.changingStoragePriority) {
            this.pendingAccessMode = mode;
            this.saveChanges(null);
        } else {
            if (this.transfer.isConfigurationLocked() || this.quarantinedCells != null || this.buildingHandlers) {
                throw new IllegalStateException("Cannot change cell access during transfer, recovery or construction");
            }
            if (this.ready) {
                this.pendingAccessMode = mode;
                this.saveChanges(null);
            } else {
                this.applyAccessMode(mode);
            }
        }
    }

    void applyPendingAccessMode() {
        if (!this.changingAccess && !this.changingStoragePriority
            && this.pendingAccessMode != null
            && !this.transfer.isConfigurationLocked()
            && this.quarantinedCells == null) {
            final AccessRestriction mode = this.pendingAccessMode;
            this.pendingAccessMode = null;
            try {
                this.applyAccessMode(mode);
            } catch (final RuntimeException failure) {
                // A native listener may already have seen the change. Never replay an uncertain notification batch.
                GTNHMELogisticsEnhancementMod.LOG.warn("ME Transfer Drive access notification failed", failure);
            }
        }
    }

    private void applyAccessMode(final AccessRestriction mode) {
        if (mode == this.accessMode) {
            return;
        }
        this.changingAccess = true;
        try {
            this.transfer.sourceAccessChanging();
            // Settle provider membership/forceUpdate callbacks using the OLD mode, before capturing our delta.
            // Native NetworkInventoryHandler retains these same wrappers and checks their permissions at call time.
            if (this.ready) {
                this.postCellArrayUpdate();
            }
            final boolean readChanged = this.accessMode.hasPermission(AccessRestriction.READ)
                != mode.hasPermission(AccessRestriction.READ);
            IGrid grid = readChanged ? this.accessNotificationGrid() : null;
            if (grid != null) {
                this.updateHandlers();
                // A previously cold cache can publish a synchronous idle-power event while finishing construction.
                grid = this.accessNotificationGrid();
            }
            final CellVisibilityChange visible = grid == null ? null : new CellVisibilityChange();
            if (visible != null) {
                visible.collect(this.handlersBySlot, -1);
            }
            this.accessMode = mode;
            for (final MEInventoryHandler<?> handler : this.handlersBySlot) {
                if (handler != null) {
                    handler.setBaseAccess(mode);
                }
            }
            if (visible != null) {
                visible.collect(this.handlersBySlot, 1);
                for (final Map.Entry<IAEStackType<?>, List<IAEStack<?>>> change : visible.deltas()
                    .entrySet()) {
                    if (this.accessNotificationGrid() != grid) {
                        break;
                    }
                    grid.<IStorageGrid>getCache(IStorageGrid.class)
                        .postAlterationOfStoredItems(change.getKey(), change.getValue(), this.actionSource);
                }
            }
            this.markDirty();
        } finally {
            this.changingAccess = false;
        }
    }

    IGrid accessNotificationGrid() {
        if (!this.ready || this.worldObj == null
            || this.worldObj.isRemote
            || this.isInvalid()
            || !this.getProxy()
                .isActive()) {
            return null;
        }
        try {
            final IGrid grid = this.getProxy()
                .getGrid();
            final IStorageGrid storage = grid.getCache(IStorageGrid.class);
            // Only an already-active native provider has a pre-existing visible quantity to change manually.
            return storage instanceof GridStorageCache && ((GridStorageCache) storage).getActiveCellProviders()
                .contains(this) ? grid : null;
        } catch (final GridAccessException unavailable) {
            return null;
        }
    }

    @Override
    public AccessRestriction getReshuffleAccess() {
        return AccessRestriction.READ_WRITE;
    }

    @Override
    @Nonnull
    @SuppressWarnings("rawtypes")
    public List<IMEInventoryHandler> getCellArray(final IAEStackType<?> type) {
        if (!this.getProxy()
            .isActive()) {
            return Collections.emptyList();
        }
        this.updateHandlers();
        final List<IMEInventoryHandler> handlers = this.cellsByType.get(type);
        return handlers == null ? Collections.emptyList() : handlers;
    }

    /** Legacy AE2 priority tools address group zero; the storage grid sorts the individual cell handlers. */
    @Override
    public int getPriority() {
        return this.getStoragePriority(0);
    }

    public int getStoragePriority(final int group) {
        DriveSlotLayout.slot(group, 0);
        return this.storagePriorities[group];
    }

    /** Legacy single-priority entry point for group zero. */
    @Override
    public void setPriority(final int priority) {
        this.setStoragePriority(0, priority);
    }

    /** Source-grid storage order only. Synchronous AE callback requests commit outside their call stack. */
    public void setStoragePriority(final int group, final int priority) {
        DriveSlotLayout.slot(group, 0);
        this.requireServer();
        if (this.changingAccess || this.changingStoragePriority) {
            this.pendingStoragePriorities[group] = priority;
            this.saveChanges(null);
            return;
        }
        if (this.transfer.isConfigurationLocked() || this.quarantinedCells != null || this.buildingHandlers) {
            throw new IllegalStateException("Cannot change storage priority during transfer, recovery or construction");
        }
        if (this.ready) {
            this.pendingStoragePriorities[group] = priority;
            this.saveChanges(null);
        } else {
            final Integer[] priorities = new Integer[DriveSlotLayout.GROUP_COUNT];
            priorities[group] = priority;
            this.applyStoragePriorities(priorities);
        }
    }

    void applyPendingStoragePriority() {
        if (!this.changingAccess && !this.changingStoragePriority
            && this.hasPendingStoragePriorities()
            && !this.transfer.isConfigurationLocked()
            && this.quarantinedCells == null) {
            // Detach this batch before notifying AE. Reentrant requests belong to the next Tick.
            final Integer[] priorities = this.pendingStoragePriorities.clone();
            Arrays.fill(this.pendingStoragePriorities, null);
            try {
                this.applyStoragePriorities(priorities);
            } catch (final RuntimeException failure) {
                // Do not replay an event whose synchronous listeners may already have observed the new order.
                GTNHMELogisticsEnhancementMod.LOG.warn("ME Transfer Drive storage priority update failed", failure);
            }
        }
    }

    private boolean hasPendingStoragePriorities() {
        for (final Integer priority : this.pendingStoragePriorities) {
            if (priority != null) {
                return true;
            }
        }
        return false;
    }

    private void applyStoragePriorities(final Integer[] priorities) {
        boolean changed = false;
        for (int group = 0; group < priorities.length; group++) {
            changed |= priorities[group] != null && priorities[group] != this.storagePriorities[group];
        }
        if (!changed) {
            return;
        }
        this.changingStoragePriority = true;
        try {
            for (int group = 0; group < priorities.length; group++) {
                if (priorities[group] != null) {
                    this.storagePriorities[group] = priorities[group];
                }
            }
            for (int slot = 0; slot < this.handlersBySlot.length; slot++) {
                final MEInventoryHandler<?> handler = this.handlersBySlot[slot];
                if (handler != null) {
                    handler.setPriority(this.storagePriorities[DriveSlotLayout.group(slot)]);
                }
            }
            // This is a GUI configuration revision, not a routing/topology change or an inventory delta.
            this.storagePriorityRevision++;
            this.saveChanges(null);
            if (this.ready) {
                this.postCellArrayUpdate();
            }
            this.markDirty();
        } finally {
            this.changingStoragePriority = false;
        }
    }

    @Override
    public void saveChanges(final IMEInventory inventory) {
        if (this.worldObj != null && !this.worldObj.isRemote) {
            this.worldObj.markTileEntityChunkModified(this.xCoord, this.yCoord, this.zCoord, this);
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private void updateHandlers() {
        if (this.handlersCached) {
            return;
        }
        if (this.buildingHandlers) {
            throw new IllegalStateException("Recursive cell handler construction");
        }

        double idlePower = 2.0;
        this.buildingHandlers = true;
        try {
            this.cellsByType.clear();
            for (final IAEStackType<?> type : this.cellStackTypes()) {
                this.cellsByType.put(type, new ArrayList<>());
            }

            for (int slot = 0; slot < DriveSlotLayout.TOTAL_SLOTS; slot++) {
                this.handlersBySlot[slot] = null;
                final ItemStack cell = this.cells.getStackInSlot(slot);
                if (cell == null) {
                    continue;
                }

                final ICellHandler cellHandler = this.findCellHandler(cell);
                if (cellHandler == null) {
                    continue;
                }

                for (final IAEStackType<?> type : this.cellStackTypes()) {
                    final IMEInventoryHandler nativeHandler = cellHandler.getCellInventory(cell, this, type);
                    if (nativeHandler == null) {
                        continue;
                    }

                    final MEInventoryHandler handler = new DriveCellHandler(
                        nativeHandler,
                        nativeHandler.getStackType(),
                        this);
                    handler.setBaseAccess(this.accessMode);
                    handler.setPriority(this.storagePriorities[DriveSlotLayout.group(slot)]);
                    this.handlersBySlot[slot] = handler;
                    this.cellsByType.get(type)
                        .add(handler);
                    idlePower += cellHandler.cellIdleDrain(cell, nativeHandler);
                    break;
                }
            }

            // setIdlePowerUsage posts a synchronous AE event. Its listeners must see the completed cache.
            this.handlersCached = true;
        } finally {
            this.buildingHandlers = false;
        }

        this.getProxy()
            .setIdlePowerUsage(idlePower);
    }

    ICellHandler findCellHandler(final ItemStack cell) {
        return AEApi.instance()
            .registries()
            .cell()
            .getHandler(cell);
    }

    Iterable<IAEStackType<?>> cellStackTypes() {
        return AEStackTypeRegistry.getAllTypes();
    }

    void postCellArrayUpdate() {
        try {
            this.getProxy()
                .getGrid()
                .postEvent(new MENetworkCellArrayUpdate());
        } catch (final GridAccessException ignored) {
            // The proxy will be registered again when the grid becomes available.
        }
    }

    private final class ProtectedCellInventory extends AppEngInternalInventory {

        ProtectedCellInventory() {
            super(TileMETransferDrive.this, DriveSlotLayout.TOTAL_SLOTS, 1);
        }

        @Override
        public void setInventorySlotContents(final int slot, final ItemStack stack) {
            if (buildingHandlers) {
                throw new IllegalStateException("Cannot replace cells while constructing their handlers");
            }
            if (changingAccess) {
                throw new IllegalStateException("Cannot replace cells while publishing access visibility");
            }
            if (changingStoragePriority) {
                throw new IllegalStateException("Cannot replace cells while updating storage priority");
            }
            if (!loadingCells && hasTransferRecovery()) {
                throw new IllegalStateException("Cell inventory is locked by a pending transfer transaction");
            }
            if (slot < 0 || slot >= DriveSlotLayout.TOTAL_SLOTS || stack != null && stack.stackSize != 1) {
                throw new IllegalArgumentException("Expected one cell in a valid slot");
            }
            super.setInventorySlotContents(slot, stack);
        }

        @Override
        public ItemStack decrStackSize(final int slot, final int amount) {
            return buildingHandlers || changingAccess
                || changingStoragePriority
                || hasTransferRecovery()
                || amount <= 0
                || slot < 0
                || slot >= DriveSlotLayout.TOTAL_SLOTS ? null : super.decrStackSize(slot, amount);
        }
    }

    private static class DriveCellHandler<T extends IAEStack<T>> extends MEInventoryHandler<T> {

        private final TileMETransferDrive drive;

        DriveCellHandler(final IMEInventory<T> inventory, final IAEStackType<T> type, final TileMETransferDrive drive) {
            super(inventory, type);
            this.drive = drive;
        }

        @Override
        public boolean canAccept(final T input) {
            return !TransferInjectionGuard.blocks(this.drive) && super.canAccept(input);
        }

        @Override
        public T injectItems(final T input, final Actionable mode, final BaseActionSource source) {
            return TransferInjectionGuard.blocks(this.drive) ? input : super.injectItems(input, mode, source);
        }

        @Override
        public AccessRestriction getReshuffleAccess() {
            return this.drive.getReshuffleAccess();
        }
    }
}
