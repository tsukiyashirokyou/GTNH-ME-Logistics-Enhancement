package com.kyou.gtnhmelogisticsenhancement.transfer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import com.kyou.gtnhmelogisticsenhancement.GTNHMELogisticsEnhancementMod;
import com.kyou.gtnhmelogisticsenhancement.tile.DriveSlotLayout;
import com.kyou.gtnhmelogisticsenhancement.tile.TileMETransferDrive;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.MachineSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IItemList;
import appeng.me.GridAccessException;
import appeng.tile.misc.TileInterface;
import appeng.util.IterationCounter;

/** Server-thread adapter. It never asks the source grid for its inventory. */
@SuppressWarnings({ "rawtypes", "unchecked" })
public final class AETransferController {

    private static final int TARGETS_PER_TICK = 4;
    private final TileMETransferDrive tile;
    private final BaseActionSource actionSource;
    private final GroupTransferSchedule schedule = new GroupTransferSchedule();
    private final GroupCursor[] groupCursors = new GroupCursor[DriveSlotLayout.GROUP_COUNT];
    private final GroupTransferFailures[] groupFailures = new GroupTransferFailures[DriveSlotLayout.GROUP_COUNT];
    private final TransferAttempt attempt = new TransferAttempt();
    private final TransferTransaction<IAEStack<?>> transaction;
    private final TransferEnergyAccount energyAccount;
    private TargetRegistry registry = new TargetRegistry();
    private RoutingCycle<IGrid> cycle;
    private RoutedTransfer<IAEStack<?>, IGrid> routed;
    private UUID transactionTargetId;
    private NBTTagCompound quarantinedRouting;
    private boolean active;
    private boolean ticking;
    private boolean recoveryDue;
    private final TransferScheduler.Work scheduledWork = this::runSlice;
    private int nextSlot;
    private int currentGroup = -1;
    private int sourceSlot = -1;
    private ItemStack sourceCell;
    private IMEInventory sourceInventory;
    private Iterator<?> types;
    private IAEStack candidate;
    private NBTBase quarantinedRecord;
    private NBTTagCompound unexpectedReturn;
    private String status = "idle";
    private long routingRevision;
    private long witnessRevision;
    private final Map<UUID, RoutingCycle.Status> lastTargetStatuses = new HashMap<>();
    private final Map<UUID, String> endpointFailures = new HashMap<>();
    private final Set<UUID> lastCycleTargets = new HashSet<>();

    public AETransferController(final TileMETransferDrive tile) {
        this.tile = tile;
        this.actionSource = new MachineSource(tile);
        this.transaction = new TransferTransaction<>(tile::markDirty);
        this.energyAccount = new TransferEnergyAccount(tile::markDirty, TransferPowerBudget.SERVER);
        for (int group = 0; group < this.groupFailures.length; group++) {
            this.groupFailures[group] = new GroupTransferFailures();
        }
    }

    public void tick() {
        if (this.ticking) {
            return;
        }
        this.ticking = true;
        try {
            if (this.tile.hasCellInventoryQuarantine()) {
                this.stop("invalid_cell_inventory");
                return;
            }
            final int dueGroups = this.schedule.tick();
            if (this.energyAccount.isPending() && !this.transaction.isPending()) {
                this.stop("recovery_UNCERTAIN");
                return;
            }
            if (this.transaction.isPending()) {
                if (this.transaction.getPhase() == TransferTransaction.Phase.RECOVERABLE && this.sourceSlot >= 0
                    && this.sourceSlot < DriveSlotLayout.TOTAL_SLOTS
                    && (dueGroups & 1 << DriveSlotLayout.group(this.sourceSlot)) != 0) {
                    this.recoveryDue = true;
                    TransferScheduler.enqueue(this.scheduledWork);
                }
                this.status = "recovery_" + this.transaction.getPhase()
                    .name();
                return;
            }
            if (this.quarantinedRouting != null) {
                this.status = "invalid_routing_configuration";
                return;
            }
            if (this.registry.isEmpty()) {
                if (dueGroups != 0 && this.retainReadyGroups() != 0) {
                    this.failReadyGroups("no_target");
                    this.status = "no_target";
                }
                this.schedule.clearReady();
                if (this.active) this.stop("idle");
                return;
            }
            if ((dueGroups != 0 || this.active) && this.retainReadyGroups() == 0) {
                if (this.active) this.stop("idle");
                return;
            }
            if (!this.active) {
                if (!this.schedule.hasReadyGroup()) {
                    return;
                }
                this.active = true;
                this.cycle = null;
            }
            TransferScheduler.enqueue(this.scheduledWork);
        } catch (final RuntimeException failure) {
            this.failReadyGroups("api_failure");
            this.stop("api_failure");
            GTNHMELogisticsEnhancementMod.LOG.warn("ME Transfer Drive stopped after an AE API failure", failure);
        } finally {
            this.ticking = false;
        }
    }

    /** The server END event services each queued device once; all AE calls remain on the game thread. */
    private boolean runSlice(final TransferScheduler.Slice budget) {
        if (this.ticking) {
            return this.active || this.recoveryDue;
        }
        this.ticking = true;
        final TransferAttempt attempt = this.attempt;
        try {
            if (this.tile.isInvalid() || this.tile.getWorldObj() == null
                || this.tile.getWorldObj().isRemote
                || !this.tile.getWorldObj()
                    .blockExists(this.tile.xCoord, this.tile.yCoord, this.tile.zCoord)
                || this.tile.getWorldObj()
                    .getTileEntity(this.tile.xCoord, this.tile.yCoord, this.tile.zCoord) != this.tile) {
                this.stop("suspended");
                return false;
            }
            if (this.transaction.isPending()) {
                if (this.energyAccount.isPending()) {
                    this.recoveryDue = false;
                    return false;
                }
                if (this.transaction.getPhase() != TransferTransaction.Phase.RECOVERABLE) {
                    this.recoveryDue = false;
                    return false;
                }
                if (this.recoveryDue && budget.transaction()) {
                    this.recoveryDue = false;
                    final int recoveryGroup = DriveSlotLayout.group(this.sourceSlot);
                    if (this.sameSource()) {
                        this.transaction.retryReturn(this.source(this.transaction.getKey()));
                    }
                    if (!this.transaction.isPending()) {
                        this.groupFailures[recoveryGroup].clear();
                        this.stop("recovered_to_source");
                        this.topologyChanged();
                    }
                }
                return this.recoveryDue;
            }
            if (!this.active) {
                return false;
            }
            if (this.energyAccount.isPending()) {
                this.stop("recovery_UNCERTAIN");
                return false;
            }
            if (this.tile.hasCellInventoryQuarantine() || this.quarantinedRouting != null) {
                this.stop("invalid_routing_configuration");
                return false;
            }
            // Cells can be removed after the Tile Tick but before the server END work slice.
            final int readyGroups = this.retainReadyGroups();
            if (this.registry.isEmpty() || readyGroups == 0) {
                this.stop("idle");
                return false;
            }
            if (!this.tile.getProxy()
                .isActive()) {
                this.failReadyGroups("source_offline");
                this.stop("source_offline");
                return false;
            }
            if (!budget.hasTime()) {
                return true;
            }
            if (this.cycle == null) {
                this.endpointFailures.clear();
                this.cycle = new RoutingCycle<>(this.registry, this::sourceGrid, this::resolveScheduledEndpoint, readyGroups);
            } else {
                this.cycle.ensureGroups(readyGroups);
            }
            if (!this.cycle.isPrepared()) {
                final RoutingCycle<IGrid> resolving = this.cycle;
                final boolean prepared = resolving.prepare(TARGETS_PER_TICK);
                if (this.cycle == resolving) {
                    if (prepared) {
                        this.lastTargetStatuses.putAll(resolving.getStatuses());
                    }
                    this.status = "resolving_targets";
                }
                return this.active;
            }
            this.selectGroup(this.schedule.nextReadyGroup());
            if (this.currentGroup >= 0 && this.cycle.targetsForGroup(this.currentGroup).isEmpty()) {
                this.failUnresolvedGroup();
                this.completeGroup("no_target");
                return this.active;
            }
            while (this.active && this.currentGroup >= 0 && budget.nextStep()) {
                attempt.target = null;
                attempt.destination = null;
                if (this.types == null) {
                    if (!budget.openCell()) {
                        break;
                    }
                    this.openNextSlot();
                    continue;
                }
                if (!this.sameSource()) {
                    this.groupFailures[this.currentGroup].finishCandidate("source_changed");
                    this.finishSlot();
                    continue;
                }
                if (this.candidate == null && !this.nextType(budget)) {
                    if (this.types != null) {
                        break;
                    }
                    continue;
                }
                if (!budget.transaction()) {
                    break;
                }
                final IAEStackType<?> type = this.sourceInventory.getStackType();
                final IAEStack<?> identity = this.candidate.copy()
                    .setStackSize(1)
                    .setCraftable(false);
                final IAEStack current = this.sourceInventory
                    .getAvailableItem((IAEStack) identity, IterationCounter.fetchNewId());
                this.routed.limitRemaining(this.quantity(identity, current, Long.MAX_VALUE));
                if (this.routed.isFinished()) {
                    this.groupFailures[this.currentGroup].finishCandidate(null);
                    this.candidate = null;
                    this.routed = null;
                    continue;
                }
                this.unexpectedReturn = null;
                final GroupTransferFailures failures = this.groupFailures[this.currentGroup];
                final RoutedTransfer<IAEStack<?>, IGrid> route = this.routed;
                final long delivered = route
                    .step(TransferStorageTypes.batchLimit(type), this.transaction, this.source(identity), target -> {
                        this.transactionTargetId = target.getBinding()
                            .getId();
                        this.endpointFailures.remove(this.transactionTargetId);
                        attempt.target = this.transactionTargetId;
                        attempt.destination = this.destination(identity, target);
                        return attempt.destination;
                    }, this.energyFor(type.getAmountPerUnit()));
                if (this.transaction.isPending()) {
                    if (attempt.target != null) {
                        failures.noteTarget(attempt.target, "recovery");
                    }
                    failures.finishCandidate("recovery");
                    this.stop(
                        "recovery_" + this.transaction.getPhase()
                            .name());
                    GTNHMELogisticsEnhancementMod.LOG.warn(
                        "ME Transfer Drive stopped: {} at {},{},{}",
                        this.status,
                        this.tile.xCoord,
                        this.tile.yCoord,
                        this.tile.zCoord);
                    break;
                }
                // A synchronous AE callback can suspend the drive during step().
                if (!this.active || this.routed != route) {
                    break;
                }
                if (route.isIsolated()) {
                    this.failChangedRoute(route);
                    break;
                }
                if (this.energyAccount.isDeferred()) {
                    failures.defer(this.tile.getProxy().isActive() ? "insufficient_energy" : "source_offline");
                    this.status = "not_accepted_or_no_energy";
                    break;
                }
                final String targetFailure = this.attemptFailure(attempt);
                if (targetFailure != null) {
                    failures.noteTarget(attempt.target, targetFailure);
                }
                if (route.isFinished()) {
                    failures.finishCandidate(route.getRemaining() == 0 ? null
                        : route.stoppedAtSource() ? "source_changed" : targetFailure == null ? "rejected" : targetFailure);
                    this.candidate = null;
                    this.routed = null;
                }
                this.status = delivered > 0 ? "transferring" : "not_accepted_or_no_energy";
            }
        } catch (final RuntimeException failure) {
            if (this.currentGroup >= 0) {
                final GroupTransferFailures failures = this.groupFailures[this.currentGroup];
                if (attempt.target != null) {
                    failures.noteTarget(attempt.target, "api_failure");
                }
                failures.finishCandidate(this.hasRecovery() ? "recovery" : "api_failure");
            } else {
                this.failReadyGroups("api_failure");
            }
            this.stop("api_failure");
            GTNHMELogisticsEnhancementMod.LOG.warn("ME Transfer Drive stopped after an AE API failure", failure);
        } finally {
            // A pending transaction must retain its exact source, never a different group's restored cursor.
            if (this.currentGroup >= 0 && !this.transaction.isPending()) {
                this.saveGroupCursor();
                this.finishSlot();
                this.currentGroup = -1;
            }
            attempt.target = null;
            attempt.destination = null;
            this.ticking = false;
        }
        return this.active;
    }

    /** Metadata and physical slots only: never open a cell or query an AE network just to decide to stay idle. */
    private int retainReadyGroups() {
        int remaining = 0;
        for (int group = 0; group < DriveSlotLayout.GROUP_COUNT; group++) {
            if (!this.schedule.isReady(group)) continue;
            if (this.hasTransferCells(group)) {
                remaining |= 1 << group;
            } else {
                this.schedule.complete(group);
                this.groupCursors[group] = null;
                this.groupFailures[group].complete();
            }
        }
        return remaining;
    }

    private boolean isTransferGroupEnabled(final int group) {
        final TargetRegistry.Route route = this.registry.getRoute(group);
        return this.registry.getFillPercent(group) > 0 && (route.getMode() == TargetRegistry.Mode.AUTOMATIC
            || route.getMode() == TargetRegistry.Mode.SPECIFIC && !route.getTargetIds()
                .isEmpty());
    }

    private boolean hasTransferCells(final int group) {
        return this.isTransferGroupEnabled(group) && this.tile.hasTransferCells(group);
    }

    private void openNextSlot() {
        if (this.nextSlot >= DriveSlotLayout.slot(this.currentGroup, 0) + DriveSlotLayout.SLOTS_PER_GROUP) {
            this.completeGroup("cycle_complete");
            return;
        }
        this.sourceSlot = this.nextSlot++;
        if (this.registry.getFillPercent(DriveSlotLayout.group(this.sourceSlot)) == 0
            || this.cycle.targetsForGroup(DriveSlotLayout.group(this.sourceSlot))
                .isEmpty()) {
            return;
        }
        this.sourceCell = this.tile.getStackInSlot(this.sourceSlot);
        this.sourceInventory = this.tile.getNativeCellHandler(this.sourceSlot);
        if (this.sourceCell == null || this.sourceInventory == null) {
            return;
        }
        final IAEStackType<?> type = this.sourceInventory.getStackType();
        if (TransferStorageTypes.batchLimit(type) == 0 || !SourceCellAccess.canTransferFrom(this.sourceInventory)) {
            return;
        }
        // The legacy API snapshots one cell synchronously. SourceCellAccess bounds this to 63 native types.
        final IItemList<?> snapshot = this.sourceInventory
            .getAvailableItems(type.createPrimitiveList(), IterationCounter.fetchNewId());
        SourceCellAccess.validateSnapshot(type, snapshot);
        this.types = snapshot.iterator();
    }

    private boolean nextType(final TransferScheduler.Slice budget) {
        while (budget.probeType()) {
            if (!this.types.hasNext()) {
                this.finishSlot();
                return false;
            }
            final IAEStack stack = (IAEStack) this.types.next();
            if (stack != null && stack.getStackSize() > 0) {
                this.candidate = stack.copy()
                    .setCraftable(false);
                this.routed = new RoutedTransfer<>(
                    stack.copy()
                        .setStackSize(1)
                        .setCraftable(false),
                    stack.getStackSize(),
                    this.cycle,
                    DriveSlotLayout.group(this.sourceSlot));
                return true;
            }
        }
        return false;
    }

    private boolean sameSource() {
        return !this.tile.isInvalid() && this.tile.getWorldObj() != null
            && this.tile.getWorldObj()
                .getTileEntity(this.tile.xCoord, this.tile.yCoord, this.tile.zCoord) == this.tile
            && this.sourceSlot >= 0
            && this.sourceSlot < DriveSlotLayout.TOTAL_SLOTS
            && this.tile.getStackInSlot(this.sourceSlot) == this.sourceCell
            && this.tile.getNativeCellHandler(this.sourceSlot) == this.sourceInventory;
    }

    private TransferTransaction.Source source(final IAEStack<?> identity) {
        return new TransferTransaction.Source() {

            @Override
            public long extract(final long amount) {
                checkOrigin();
                if (!tile.getProxy()
                    .isActive()) {
                    return 0;
                }
                final IAEStack result = sourceInventory
                    .extractItems(stack(identity, amount), Actionable.MODULATE, actionSource);
                final long extracted = quantity(identity, result, amount);
                sourceChanged(identity, -extracted);
                return extracted;
            }

            @Override
            public long restore(final long amount) {
                checkOrigin();
                final IAEStack leftover = sourceInventory
                    .injectItems(stack(identity, amount), Actionable.MODULATE, actionSource);
                final long restored = amount - quantity(identity, leftover, amount);
                sourceChanged(identity, restored);
                return restored;
            }

            private void checkOrigin() {
                if (!sameSource() || !SourceCellAccess.canTransferFrom(sourceInventory)) {
                    throw new IllegalStateException("Original cell is no longer available for this transaction");
                }
            }
        };
    }

    private GridStorageDestination destination(final IAEStack<?> identity,
        final RoutingCycle.Target<IGrid> target) {
        final RoutingCycle<IGrid> currentCycle = this.cycle;
        final RoutedTransfer<IAEStack<?>, IGrid> currentRoute = this.routed;
        return new GridStorageDestination(
            identity,
            this.tile,
            this.actionSource,
            () -> this.cycle == currentCycle && currentRoute.canContinueFallback() && currentCycle.canUse(target)
                    ? target.getGrid()
                        .<IStorageGrid>getCache(IStorageGrid.class)
                        .getMEMonitor(identity.getStackType())
                    : null,
            (result, maximum) -> this.quantity(identity, result, maximum),
            this.registry.getFillPercent(DriveSlotLayout.group(this.sourceSlot)));
    }

    private String attemptFailure(final TransferAttempt attempt) {
        if (attempt.destination == null) return null;
        final String failure = attempt.destination.getFailure();
        return "target_changed".equals(failure) ? this.endpointFailures.getOrDefault(attempt.target, failure) : failure;
    }

    private static final class TransferAttempt {

        private UUID target;
        private GridStorageDestination destination;
    }

    private void failReadyGroups(final String reason) {
        for (int group = 0; group < this.groupFailures.length; group++) {
            if (this.schedule.isReady(group)) {
                this.groupFailures[group].finishCandidate(reason);
            }
        }
    }

    private void failUnresolvedGroup() {
        final GroupTransferFailures failures = this.groupFailures[this.currentGroup];
        for (final TransferTarget target : this.registry.byPriority(1 << this.currentGroup)) {
            final UUID id = target.getId();
            failures.noteTarget(id, this.endpointFailures.getOrDefault(id, "target_offline"));
        }
        failures.finishCandidate("no_target");
    }

    private void failChangedRoute(final RoutedTransfer<IAEStack<?>, IGrid> route) {
        final String status = "topology_changed_waiting_next_cycle";
        if (!this.cycle.isSourceValid()) {
            this.failReadyGroups("source_changed");
            this.stop(status);
            return;
        }
        final GroupTransferFailures failures = this.groupFailures[this.currentGroup];
        final RoutingCycle.Target<IGrid> changed = route.getChangedTarget();
        final String reason;
        if (changed == null) {
            reason = "target_changed";
        } else {
            final TransferTarget binding = changed.getBinding();
            final UUID id = binding.getId();
            this.endpointFailures.remove(id);
            final RoutingCycle.Endpoint<IGrid> current = this.resolveScheduledEndpoint(binding);
            if (current != null) {
                current.isAvailable();
            }
            reason = this.endpointFailures.getOrDefault(id, "target_changed");
            failures.noteTarget(id, reason);
        }
        failures.finishCandidate(reason);
        this.completeGroup(status);
    }

    private void completeGroup(final String status) {
        this.schedule.complete(this.currentGroup);
        this.groupCursors[this.currentGroup] = null;
        this.groupFailures[this.currentGroup].complete();
        this.currentGroup = -1;
        this.active = this.schedule.hasReadyGroup();
        this.finishSlot();
        if (!this.active) {
            this.cycle = null;
        }
        this.status = status;
    }

    private void sourceChanged(final IAEStack<?> identity, final long delta) {
        this.tile.saveChanges(this.sourceInventory);
        if (delta != 0 && this.tile.getProxy()
            .isActive()
            && this.tile.getAccessMode()
                .hasPermission(AccessRestriction.READ)) {
            try {
                this.tile.getProxy()
                    .getStorage()
                    .postAlterationOfStoredItems(
                        identity.getStackType(),
                        Collections.singletonList(stack(identity, delta)),
                        this.actionSource);
            } catch (final GridAccessException ignored) {
                // Re-registration after reconnect enumerates the native cells again.
            }
        }
    }

    private TransferTransaction.Energy energyFor(final int unit) {
        return new TransferTransaction.Energy() {

            @Override
            public long reserve(final long amount) {
                return reserveEnergy(amount, unit);
            }

            @Override
            public void settle(final long delivered, final boolean certain) {
                energyAccount.settle(delivered, certain);
            }

            @Override
            public boolean isDeferred() {
                return energyAccount.isDeferred();
            }
        };
    }

    private long reserveEnergy(final long amount, final int amountPerUnit) {
        if (amount <= 0) {
            this.energyAccount.skip(false);
            return 0;
        }
        try {
            if (!this.tile.getProxy()
                .isActive()) {
                this.energyAccount.skip(true);
                return 0;
            }
            final IGrid original = this.sourceGrid();
            final IEnergyGrid energy = this.tile.getProxy()
                .getEnergy();
            final double multiplier = PowerMultiplier.CONFIG.multiply(1.0);
            return this.energyAccount.bind(original, new TransferEnergyAccount.Port() {

                @Override
                public boolean valid() {
                    return !tile.isInvalid() && sourceGrid() == original
                        && original.<IEnergyGrid>getCache(IEnergyGrid.class) == energy;
                }

                @Override
                public boolean infinite() {
                    return energy.getHasInfiniteStore();
                }

                @Override
                public double stored() {
                    return energy.getStoredPower();
                }

                @Override
                public double capacity() {
                    return energy.getMaxStoredPower();
                }

                @Override
                public double idle() {
                    return energy.getIdlePowerUsage() * multiplier;
                }

                @Override
                public double extract(final double physical, final boolean simulate) {
                    return energy.extractAEPower(
                        physical,
                        simulate ? Actionable.SIMULATE : Actionable.MODULATE,
                        PowerMultiplier.ONE);
                }

                @Override
                public double refund(final double physical) {
                    return energy.injectPower(physical, Actionable.MODULATE);
                }
            }, amountPerUnit, multiplier)
                .reserve(amount);
        } catch (final GridAccessException unavailable) {
            this.energyAccount.skip(true);
            return 0;
        }
    }

    private IGrid sourceGrid() {
        final IGridNode source = this.tile.getActionableNode();
        return source == null ? null : source.getGrid();
    }

    private boolean loaded(final TransferTarget target) {
        return this.tile.getWorldObj() != null && target.getDimension() == this.tile.getWorldObj().provider.dimensionId
            && this.tile.getWorldObj()
                .getChunkProvider()
                .chunkExists(target.getX() >> 4, target.getZ() >> 4);
    }

    private RoutingCycle.Endpoint<IGrid> resolveEndpoint(final TransferTarget target) {
        return this.resolveEndpoint(target, reason -> {});
    }

    private RoutingCycle.Endpoint<IGrid> resolveScheduledEndpoint(final TransferTarget target) {
        final UUID id = target.getId();
        return this.resolveEndpoint(target, reason -> this.endpointFailures.put(id, reason));
    }

    private RoutingCycle.Endpoint<IGrid> resolveEndpoint(final TransferTarget target, final Consumer<String> failure) {
        if (!this.loaded(target)) {
            failure.accept("target_unloaded");
            return null;
        }
        final TileInterface targetTile = DualInterfaceTarget.resolve(
            this.tile.getWorldObj()
                .getTileEntity(target.getX(), target.getY(), target.getZ()));
        if (targetTile == null) {
            failure.accept("target_missing");
            return null;
        }
        final IGridNode node = targetTile.getGridNode(ForgeDirection.UNKNOWN);
        final IGrid grid = node == null ? null : node.getGrid();
        if (grid == null) {
            failure.accept("target_offline");
            return null;
        }
        return new RoutingCycle.Endpoint<>(
            grid,
            () -> {
                if (!this.loaded(target)) {
                    failure.accept("target_unloaded");
                    return null;
                }
                if (targetTile.isInvalid()
                    || this.tile.getWorldObj()
                        .getTileEntity(target.getX(), target.getY(), target.getZ()) != targetTile
                    || targetTile.getGridNode(ForgeDirection.UNKNOWN) != node) {
                    failure.accept("target_changed");
                    return null;
                }
                final IGrid current = node.getGrid();
                if (current != grid) {
                    failure.accept(current == null ? "target_offline" : "target_changed");
                }
                return current;
            },
            () -> {
                final String reason = node.isActive() ? this.injectionFailure(grid) : "target_offline";
                if (reason == null) {
                    return true;
                }
                failure.accept(reason);
                return false;
            });
    }

    private String injectionFailure(final IGrid grid) {
        final IGridNode source = this.tile.getActionableNode();
        final IGrid sourceGrid = source == null ? null : source.getGrid();
        if (source == null || !source.isActive()
            || sourceGrid == null
            || !this.tile.getProxy()
                .isActive()) {
            return "source_offline";
        }
        if (sourceGrid == grid) {
            return "target_same_grid";
        }
        final ISecurityGrid security = grid.getCache(ISecurityGrid.class);
        final ISecurityGrid sourceSecurity = sourceGrid.getCache(ISecurityGrid.class);
        final int player = sourceSecurity.isAvailable() ? sourceSecurity.getOwner() : source.getPlayerID();
        return security.hasPermission(player, SecurityPermissions.INJECT) ? null : "permission_denied";
    }

    private static IAEStack<?> stack(final IAEStack<?> identity, final long amount) {
        return identity.copy()
            .setStackSize(amount)
            .setCraftable(false);
    }

    private long quantity(final IAEStack<?> identity, final IAEStack<?> result, final long maximum) {
        try {
            return GridStorageDestination.checkedQuantity(identity, result, maximum);
        } catch (final IllegalStateException invalid) {
            if (this.transaction.isPending()) {
                this.unexpectedReturn = new NBTTagCompound();
                result.writeToNBT(this.unexpectedReturn);
                this.unexpectedReturn.setString(
                    "type",
                    result.getStackType()
                        .getId());
                this.tile.markDirty();
            }
            throw invalid;
        }
    }

    private void finishSlot() {
        this.types = null;
        this.candidate = null;
        this.routed = null;
        this.sourceSlot = -1;
        this.sourceCell = null;
        this.sourceInventory = null;
    }

    private void selectGroup(final int group) {
        this.currentGroup = group;
        if (group < 0) {
            this.active = false;
            return;
        }
        final GroupCursor cursor = this.groupCursors[group];
        this.nextSlot = cursor == null ? DriveSlotLayout.slot(group, 0) : cursor.nextSlot;
        this.sourceSlot = cursor == null ? -1 : cursor.sourceSlot;
        this.sourceCell = cursor == null ? null : cursor.sourceCell;
        this.sourceInventory = cursor == null ? null : cursor.sourceInventory;
        this.types = cursor == null ? null : cursor.types;
        this.candidate = cursor == null ? null : cursor.candidate;
        this.routed = cursor == null ? null : cursor.routed;
    }

    private void saveGroupCursor() {
        final GroupCursor cursor = this.groupCursors[this.currentGroup] == null ? new GroupCursor()
            : this.groupCursors[this.currentGroup];
        cursor.nextSlot = this.nextSlot;
        cursor.sourceSlot = this.sourceSlot;
        cursor.sourceCell = this.sourceCell;
        cursor.sourceInventory = this.sourceInventory;
        cursor.types = this.types;
        cursor.candidate = this.candidate;
        cursor.routed = this.routed;
        this.groupCursors[this.currentGroup] = cursor;
    }

    /** At most one bounded (<=63 native types) cell snapshot per physical group. */
    private static final class GroupCursor {

        private int nextSlot;
        private int sourceSlot;
        private ItemStack sourceCell;
        private IMEInventory sourceInventory;
        private Iterator<?> types;
        private IAEStack candidate;
        private RoutedTransfer<IAEStack<?>, IGrid> routed;
    }

    private void stop(final String reason) {
        TransferScheduler.remove(this.scheduledWork);
        this.recoveryDue = false;
        if (!this.energyAccount.isPending()) {
            this.energyAccount.detach();
        }
        this.active = false;
        this.currentGroup = -1;
        this.schedule.clearReady();
        for (int group = 0; group < this.groupCursors.length; group++) {
            this.groupCursors[group] = null;
            this.groupFailures[group].endPass();
        }
        this.endpointFailures.clear();
        this.cycle = null;
        if (!this.transaction.isPending()) {
            this.finishSlot();
        } else {
            this.types = null;
            this.candidate = null;
            this.routed = null;
        }
        this.status = reason;
    }

    public boolean hasRecovery() {
        return this.transaction.isPending() || this.energyAccount.isPending();
    }

    public void suspend() {
        this.topologyChanged();
        this.stop("suspended");
    }

    public UUID registerTarget(final TransferTarget target) {
        this.requireEditable();
        this.validateBinding(target);
        final UUID id = this.registry.register(target);
        this.routingChanged();
        return id;
    }

    public List<TransferTarget> getTargets() {
        return this.registry.getTargets();
    }

    public void updateTarget(final UUID id, final String name, final int priority) {
        this.requireEditable();
        this.registry.updateMetadata(id, name, priority);
        this.routingChanged();
    }

    public void removeTarget(final UUID id) {
        this.requireEditable();
        this.registry.remove(id);
        this.routingChanged();
    }

    public void setRoute(final int group, final TargetRegistry.Route route) {
        this.requireEditable();
        this.registry.setRoute(group, route);
        this.routingChanged();
    }

    public TargetRegistry.Route getRoute(final int group) {
        return this.registry.getRoute(group);
    }

    public int getFillPercent(final int group) {
        return this.registry.getFillPercent(group);
    }

    public void setFillPercent(final int group, final int percent) {
        this.requireEditable();
        TransferFillLimit.validate(percent);
        if (this.registry.getFillPercent(group) != percent) {
            this.registry.setFillPercent(group, percent);
            this.routingChanged();
        }
    }

    public RoutingCycle.Status getTargetStatus(final UUID id) {
        final RoutingCycle.Status activeStatus = this.cycle == null ? RoutingCycle.Status.UNVALIDATED
            : this.cycle.getStatus(id);
        return activeStatus == RoutingCycle.Status.UNVALIDATED
            ? this.lastTargetStatuses.getOrDefault(id, RoutingCycle.Status.UNVALIDATED) : activeStatus;
    }

    public String getGroupFailure(final int group) {
        if (this.hasRecovery() && this.sourceSlot >= 0
            && this.sourceSlot < DriveSlotLayout.TOTAL_SLOTS
            && DriveSlotLayout.group(this.sourceSlot) == group) {
            return "recovery";
        }
        return this.groupFailures[group].getReason();
    }

    public String getTargetFailure(final int group, final UUID id) {
        return this.groupFailures[group].getTargetReason(id);
    }

    public boolean wasCycleDetected(final UUID id) {
        return this.lastCycleTargets.contains(id);
    }

    /** Explicit discard of configuration, including quarantined malformed NBT. Does not clear a transaction. */
    public void resetRoutingConfiguration() {
        if (this.ticking || this.hasRecovery()) {
            throw new IllegalStateException("Cannot reset routing during a transfer or recovery");
        }
        this.registry = new TargetRegistry();
        this.quarantinedRouting = null;
        this.routingChanged();
    }

    private void requireEditable() {
        if (this.isConfigurationLocked() || this.tile.hasCellInventoryQuarantine()) {
            throw new IllegalStateException("Cannot edit pending, active-call, or damaged transfer state");
        }
    }

    public boolean isConfigurationLocked() {
        return this.ticking || this.hasRecovery() || this.quarantinedRouting != null;
    }

    private void validateBinding(final TransferTarget target) {
        if (target == null || this.tile.getWorldObj() != null
            && target.getDimension() != this.tile.getWorldObj().provider.dimensionId) {
            throw new IllegalArgumentException("Target must be in the same dimension");
        }
        if (this.tile.getWorldObj() == null) {
            return;
        }
        if (this.loaded(target) && DualInterfaceTarget.resolve(
            this.tile.getWorldObj()
                .getTileEntity(target.getX(), target.getY(), target.getZ())) == null) {
            throw new IllegalArgumentException("Loaded target must be a block ME Dual Interface");
        }
        final long generation = this.witnessRevision;
        final IGrid source = this.sourceGrid();
        final RoutingCycle.Endpoint<IGrid> endpoint = this.resolveEndpoint(target);
        if (source == null || endpoint == null) {
            throw new BindingCycleException(false);
        }
        if (endpoint.getGrid() == source) {
            throw new IllegalArgumentException("Loaded target must be an interface on another grid");
        }
        final List<RouteGraph.Link<IGrid>> roots = Collections.singletonList(
            new RouteGraph.Link<>(endpoint.getGrid(), endpoint::isOnOriginalGrid));
        for (final IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            if (TransferStorageTypes.batchLimit(type) == 0) continue;
            // Automatic groups may use a new binding even when no local cell of this type is installed yet.
            final RouteGraph<IGrid> graph = this.buildGraph(type, source, roots);
            if (!graph.completeCheck() || this.sourceGrid() != source || this.witnessRevision != generation) {
                throw new BindingCycleException(false);
            }
            if (graph.blocks(endpoint.getGrid())) {
                throw new BindingCycleException(true);
            }
        }
    }

    public static final class BindingCycleException extends IllegalStateException {

        public final boolean cycleFound;

        private BindingCycleException(final boolean cycleFound) {
            super(cycleFound ? "Target has a transfer path back to the source" : "Could not finish binding cycle check");
            this.cycleFound = cycleFound;
        }
    }

    private void routingChanged() {
        this.routingRevision++;
        this.topologyChanged();
        this.stop("routing_changed");
        this.clearGroupFailures();
        this.tile.markDirty();
    }

    private void clearGroupFailures() {
        for (final GroupTransferFailures failures : this.groupFailures) {
            failures.clear();
        }
    }

    public int getPeriodSeconds() {
        return this.getPeriodSeconds(0);
    }

    public int getPeriodSeconds(final int group) {
        return this.schedule.getSeconds(group);
    }

    public void setPeriodSeconds(final int value) {
        this.setPeriodSeconds(0, value);
    }

    public void setPeriodSeconds(final int group, final int value) {
        this.requireEditable();
        this.schedule.setSeconds(group, value);
        this.routingRevision++;
        this.groupCursors[group] = null;
        this.groupFailures[group].clear();
        this.active = !this.registry.isEmpty() && this.schedule.hasReadyGroup();
        if (!this.active) {
            TransferScheduler.remove(this.scheduledWork);
            this.cycle = null;
        }
        this.tile.markDirty();
    }

    public void sourceAccessChanging() {
        this.requireEditable();
        this.routingChanged();
    }

    public String getStatus() {
        return this.status;
    }

    public void writeToNBT(final NBTTagCompound data) {
        this.schedule.writeToNBT(data);
        data.removeTag("transferRouting");
        data.removeTag("invalidTransferRouting");
        if (this.quarantinedRouting != null) {
            data.setTag("invalidTransferRouting", this.quarantinedRouting.copy());
        } else {
            data.setTag("transferRouting", TargetRegistryNbt.write(this.registry));
        }
        data.removeTag("transferRecovery");
        if (this.quarantinedRecord != null) {
            RecoveryEvidence.write(data, this.quarantinedRecord);
        } else if (this.transaction.isPending()) {
            data.setTag(
                "transferRecovery",
                RecoveryEvidence
                    .snapshot(this.transaction, this.sourceSlot, this.transactionTargetId, this.unexpectedReturn));
        }
        this.energyAccount.write(data);
    }

    public void readFromNBT(final NBTTagCompound data) {
        this.stop("loaded");
        this.energyAccount.read(data);
        this.schedule.readFromNBT(data);
        this.readRouting(data);
        if (data.hasKey("transferRecovery")) {
            this.quarantinedRecord = RecoveryEvidence.read(data);
            this.sourceSlot = this.quarantinedRecord instanceof NBTTagCompound
                ? ((NBTTagCompound) this.quarantinedRecord).getInteger("slot")
                : -1;
            // Preserve the exact serialized record, including unknown or damaged fields. It is evidence, not stock.
            this.transaction.quarantine(null, TransferTransaction.Phase.UNCERTAIN, 0, 0, 0);
            this.status = "recovery_requires_reconciliation";
        }
    }

    private void readRouting(final NBTTagCompound data) {
        this.routingRevision++;
        this.topologyChanged();
        this.clearGroupFailures();
        this.registry = new TargetRegistry();
        this.quarantinedRouting = null;
        if (data.hasKey("invalidTransferRouting")) {
            this.quarantinedRouting = new NBTTagCompound();
            this.quarantinedRouting.setTag(
                "invalidTransferRouting",
                data.getTag("invalidTransferRouting")
                    .copy());
            if (data.hasKey("invalidTransferRouting", 10)) {
                this.quarantinedRouting = (NBTTagCompound) data.getCompoundTag("invalidTransferRouting")
                    .copy();
            }
            this.status = "invalid_routing_configuration";
            return;
        }
        try {
            if (data.hasKey("transferRouting")) {
                if (!data.hasKey("transferRouting", 10)) {
                    throw new IllegalArgumentException("Invalid routing tag type");
                }
                this.registry = TargetRegistryNbt.read(data.getCompoundTag("transferRouting"));
            }
        } catch (final RuntimeException invalid) {
            this.quarantinedRouting = new NBTTagCompound();
            this.quarantinedRouting.setTag(
                "transferRouting",
                data.getTag("transferRouting")
                    .copy());
            this.status = "invalid_routing_configuration";
        }
    }

    public void topologyChanged() {
        this.witnessRevision++;
        this.lastTargetStatuses.clear();
        this.lastCycleTargets.clear();
    }

    public long getConfigurationRevision() {
        return this.routingRevision;
    }

    public RouteGraph.Device<IGrid> routingWitness(final IAEStackType<?> transferType) {
        return new RouteGraph.Device<IGrid>() {

            @Override
            public IGrid sourceGrid() {
                return tile.getWorldObj() != null && !tile.getWorldObj().isRemote
                    && !tile.isInvalid()
                    && tile.getWorldObj()
                        .getChunkProvider()
                        .chunkExists(tile.xCoord >> 4, tile.zCoord >> 4)
                    && tile.getWorldObj()
                        .getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) == tile
                    && tile.getProxy()
                        .isActive()
                    && !tile.hasTransferRecovery()
                    && quarantinedRouting == null ? AETransferController.this.sourceGrid() : null;
            }

            @Override
            public long revision() {
                return witnessRevision;
            }

            @Override
            public List<TransferTarget> candidates() {
                return registry.routedBindings(transferableGroups(transferType));
            }

            @Override
            public RouteGraph.Link<IGrid> resolve(final TransferTarget target) {
                final RoutingCycle.Endpoint<IGrid> endpoint = resolveEndpoint(target);
                return endpoint == null ? null : new RouteGraph.Link<>(endpoint.getGrid(), endpoint::isAvailable);
            }
        };
    }

    public enum CycleCheck {
        CLEAR,
        FOUND,
        NO_ROUTES,
        INCOMPLETE
    }

    public CycleCheck checkTransferCycles() {
        this.requireEditable();
        this.lastCycleTargets.clear();
        final IGrid source = this.sourceGrid();
        if (source == null || !this.tile.getProxy()
            .isActive()) {
            return CycleCheck.NO_ROUTES;
        }
        final long generation = this.witnessRevision;
        final RoutingCycle<IGrid> snapshot = new RoutingCycle<>(this.registry, this::sourceGrid, this::resolveEndpoint);
        snapshot.prepare(TargetRegistry.MAX_TARGETS);
        if (!snapshot.hasResolvedTargets()) {
            return CycleCheck.NO_ROUTES;
        }
        final Set<UUID> detected = new HashSet<>();
        boolean checked = false;
        boolean incomplete = false;
        for (final IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            if (TransferStorageTypes.batchLimit(type) == 0) continue;
            final boolean[] eligible = this.transferableGroups(type);
            final List<RouteGraph.Link<IGrid>> roots = new ArrayList<>();
            final Set<IGrid> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int group = 0; group < DriveSlotLayout.GROUP_COUNT; group++) {
                if (!eligible[group]) continue;
                for (final RoutingCycle.Target<IGrid> target : snapshot.targetsForGroup(group)) {
                    if (seen.add(target.getGrid())) {
                        roots.add(new RouteGraph.Link<>(target.getGrid(), target::isAvailable));
                    }
                }
            }
            if (roots.isEmpty()) continue;
            final RouteGraph<IGrid> graph = this.buildGraph(type, source, roots);
            if (!graph.completeCheck()) {
                incomplete = true;
                continue;
            }
            checked = true;
            for (final TransferTarget target : this.registry.routedBindings(eligible)) {
                if (graph.blocks(snapshot.getResolvedGrid(target.getId()))) {
                    detected.add(target.getId());
                }
            }
        }
        if (this.sourceGrid() != source || this.witnessRevision != generation) return CycleCheck.INCOMPLETE;
        this.lastCycleTargets.addAll(detected);
        if (incomplete) return CycleCheck.INCOMPLETE;
        if (!detected.isEmpty()) return CycleCheck.FOUND;
        return checked ? CycleCheck.CLEAR : CycleCheck.NO_ROUTES;
    }

    private RouteGraph<IGrid> buildGraph(final IAEStackType<?> transferType, final IGrid source,
        final List<RouteGraph.Link<IGrid>> roots) {
        return new RouteGraph<>(source, roots, new RouteGraph.Topology<IGrid>() {

            @Override
            public long generation() {
                return witnessRevision;
            }

            @Override
            public Iterator<RouteGraph.Device<IGrid>> devices(final IGrid grid) {
                final Iterator<IGridNode> nodes = grid.getMachines(TileMETransferDrive.class)
                    .iterator();
                return new Iterator<RouteGraph.Device<IGrid>>() {

                    @Override
                    public boolean hasNext() {
                        return nodes.hasNext();
                    }

                    @Override
                    public RouteGraph.Device<IGrid> next() {
                        return ((TileMETransferDrive) nodes.next()
                            .getMachine()).getTransferRoutingWitness(transferType);
                    }
                };
            }
        });
    }

    private boolean[] transferableGroups(final IAEStackType<?> type) {
        final boolean[] groups = new boolean[DriveSlotLayout.GROUP_COUNT];
        if (TransferStorageTypes.batchLimit(type) == 0) {
            return groups;
        }
        for (int group = 0; group < DriveSlotLayout.GROUP_COUNT; group++) {
            if (!this.hasTransferCells(group)) continue;
            final int first = DriveSlotLayout.slot(group, 0);
            for (int slot = first; slot < first + DriveSlotLayout.SLOTS_PER_GROUP; slot++) {
                if (this.tile.getStackInSlot(slot) == null) continue;
                final IMEInventory<?> inventory = this.tile.getNativeCellHandler(slot);
                if (inventory != null && inventory.getStackType() == type
                    && SourceCellAccess.canTransferFrom(inventory)) {
                    groups[group] = true;
                    break;
                }
            }
        }
        return groups;
    }
}
