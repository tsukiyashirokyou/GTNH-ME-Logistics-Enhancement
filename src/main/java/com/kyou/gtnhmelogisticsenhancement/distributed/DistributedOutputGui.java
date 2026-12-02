package com.kyou.gtnhmelogisticsenhancement.distributed;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.StatCollector;
import net.minecraftforge.fluids.FluidStack;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.FluidDrawable;
import com.cleanroommc.modularui.drawable.ItemDrawable;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.sync.DoubleSyncValue;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.cleanroommc.modularui.value.sync.InteractionSyncHandler;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.value.sync.SyncHandler;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.SlotGroupWidget;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;
import com.kyou.gtnhmelogisticsenhancement.gui.CompactAmount;
import com.kyou.gtnhmelogisticsenhancement.gui.MachineGuiTheme;

/** Shared MUI2 construction, following GT's own common-side GUI factories. No net.minecraft.client references. */
public final class DistributedOutputGui {

    private DistributedOutputGui() {}

    public static <K> ModularPanel build(final DistributedOutputHost<K> bus, final PosGuiData data,
        final PanelSyncManager sync, final UISettings settings, final boolean fluid,
        final Function<K, DisplayIcon> icons) {
        settings.canInteractWith(bus::canConfigure);
        final ViewSync<K> view = new ViewSync<>(bus, sync, fluid, icons);
        final ModularPanel panel = MachineGuiTheme
            .panel(fluid ? "distributedFluidHatch" : "distributedItemBus", 232, 230, IKey.lang(view.prefix + "name"));
        sync.syncValue("busView", view);
        final IntSyncValue partitions = new IntSyncValue(
            () -> bus.state()
                .store()
                .partitions(),
            value -> {
                if (authorized(bus, sync) && !bus.state()
                    .locked() && value >= 1 && value <= 16) bus.configurePartitions(value);
            }).allowC2S();
        final DoubleSyncValue period = new DoubleSyncValue(
            () -> bus.state()
                .periodSeconds(),
            value -> {
                if (authorized(bus, sync) && !bus.state()
                    .locked() && value >= 2 && value <= DistributedOutputState.MAX_PERIOD_SECONDS)
                    bus.configurePeriod(DistributedOutputState.ticksFromSeconds(value));
            }).allowC2S();

        panel.child(MachineGuiTheme.surface(8, 25, 216, 29, MachineGuiTheme.SURFACE));
        panel.child(
            MachineGuiTheme.label(IKey.lang("gtnhmelogisticsenhancement.output.cell"), MachineGuiTheme.MUTED)
                .pos(12, 27));
        panel.child(new ItemSlot().slot(new ModularSlot(bus.machine().inventoryHandler, 0) {

            @Override
            public boolean isItemValid(final ItemStack stack) {
                return authorized(bus, sync) && !bus.state()
                    .locked() && bus.acceptsCapacityCard(stack) && super.isItemValid(stack);
            }

            @Override
            public boolean canTakeStack(final EntityPlayer player) {
                return authorized(bus, sync) && !bus.state()
                    .locked() && super.canTakeStack(player);
            }
        }.singletonSlotGroup())
            .background(MachineGuiTheme.SLOT)
            .pos(13, 36)
            .tooltipDynamic(tooltip -> {
                tooltip.addLine(view.text("card_note"));
                tooltip.addLine(view.text("card_contents_note"));
                if (!view.validCard) tooltip.addLine(DistributedOutputText.capacity(false));
            }));
        panel.child(
            MachineGuiTheme.label(IKey.lang(view.prefix + "partitions"), MachineGuiTheme.MUTED)
                .pos(40, 27));
        panel.child(
            new TextFieldWidget().value(partitions)
                .numbersInt(1, 16)
                .acceptsExpressions(false)
                .setMaxLength(2)
                .setTextColor(MachineGuiTheme.TEXT)
                .background(MachineGuiTheme.SLOT)
                .size(43, 13)
                .pos(40, 38));
        panel.child(
            MachineGuiTheme.label(IKey.lang(view.prefix + "period"), MachineGuiTheme.MUTED)
                .pos(100, 27));
        panel.child(
            new TextFieldWidget().value(period)
                .numbersDouble(2, DistributedOutputState.MAX_PERIOD_SECONDS)
                .acceptsExpressions(false)
                .setMaxLength(12)
                .setTextColor(MachineGuiTheme.TEXT)
                .background(MachineGuiTheme.SLOT)
                .size(68, 13)
                .pos(100, 38));
        panel.child(
            MachineGuiTheme.label(IKey.dynamic(view::status), MachineGuiTheme.MUTED)
                .color(() -> view.fault.isEmpty() && view.validCard ? MachineGuiTheme.MUTED : MachineGuiTheme.WARNING)
                .alignment(Alignment.Center)
                .size(51, 28)
                .maxWidth(51)
                .scale(0.8f)
                .pos(171, 25)
                .tooltipDynamic(tooltip -> {
                    tooltip.addLine(
                        view.text("network", DistributedOutputText.network(view.active, view.powered, view.booting)));
                    if (!view.fault.isEmpty()) tooltip.addLine(DistributedOutputText.diagnostic(view.fault));
                    if (!view.validCard) tooltip.addLine(DistributedOutputText.capacity(false));
                }));

        panel.child(MachineGuiTheme.surface(8, 57, 216, 14, MachineGuiTheme.INSET));
        panel.child(
            MachineGuiTheme
                .label(
                    IKey.dynamic(() -> view.text("stock", view.shortTotal, view.shortCapacity)),
                    MachineGuiTheme.TEXT)
                .pos(13, 60)
                .tooltipDynamic(tooltip -> {
                    tooltip.addLine(view.text("stock_exact", view.total, view.capacity));
                    tooltip.addLine(view.text("quota", view.quota));
                }));

        panel.child(MachineGuiTheme.surface(8, 73, 216, 63, MachineGuiTheme.SURFACE));
        panel.child(stockTab(view, false, IKey.lang(view.prefix + "normal")).pos(8, 73));
        panel.child(
            stockTab(view, true, IKey.dynamic(() -> view.text("retained", view.emergencyCount))).pos(117, 73)
                .tooltipDynamic(tooltip -> {
                    tooltip.addLine(view.text("quantity", view.emergencyTotal));
                    tooltip.addLine(view.text("emergency_note"));
                }));
        for (int slot = 0; slot < 16; slot++) {
            final int x = 19 + slot % 8 * 25;
            final int y = 89 + slot / 8 * 23;
            addReadOnly(panel, view, slot, x, y);
            addReadOnly(panel, view, 16 + slot, x, y);
        }
        panel.child(
            MachineGuiTheme.label(IKey.lang("container.inventory"), MachineGuiTheme.MUTED)
                .pos(35, 138));
        panel.child(pageButton(bus, view, -1).pos(123, 136));
        panel.child(
            MachineGuiTheme
                .label(IKey.dynamic(() -> view.text("page", view.page + 1, view.pages)), MachineGuiTheme.MUTED)
                .alignment(Alignment.Center)
                .size(40, 12)
                .pos(139, 136)
                .setEnabledIf(widget -> view.showRetained && view.pages > 1));
        panel.child(pageButton(bus, view, 1).pos(181, 136));
        panel.child(
            SlotGroupWidget.playerInventory((index, slot) -> slot.background(MachineGuiTheme.SLOT))
                .pos(35, 148));
        return panel;
    }

    private static ButtonWidget<?> stockTab(final ViewSync<?> view, final boolean retained, final IKey caption) {
        return MachineGuiTheme.button()
            .size(107, 14)
            .child(
                MachineGuiTheme.label(caption, MachineGuiTheme.TEXT)
                    .color(() -> view.showRetained == retained ? MachineGuiTheme.WHITE : MachineGuiTheme.TEXT)
                    .alignment(Alignment.Center)
                    .full())
            .onUpdateListener(button -> {
                final boolean selected = view.showRetained == retained;
                button.background(selected ? MachineGuiTheme.SELECTED_BUTTON : MachineGuiTheme.BUTTON);
                button.hoverBackground(selected ? MachineGuiTheme.SELECTED_BUTTON : MachineGuiTheme.HOVER_BUTTON);
            })
            .onMousePressed(mouse -> {
                if (mouse != 0) return false;
                view.showRetained = retained;
                return true;
            });
    }

    private static ButtonWidget<?> pageButton(final DistributedOutputHost<?> bus, final ViewSync<?> view,
        final int delta) {
        return MachineGuiTheme.button()
            .size(16, 12)
            .child(
                MachineGuiTheme.label(IKey.str(delta < 0 ? "<" : ">"), MachineGuiTheme.TEXT)
                    .alignment(Alignment.Center)
                    .full())
            .setEnabledIf(widget -> view.showRetained && view.pages > 1)
            .syncHandler(
                new InteractionSyncHandler().setOnMousePressed(
                    mouse -> { if (mouse.mouseButton == 0 && authorized(bus, view.panel)) view.movePage(delta); }));
    }

    private static boolean authorized(final DistributedOutputHost<?> bus, final PanelSyncManager sync) {
        return sync.isClient()
            || bus.canConfigure(sync.getPlayer()) && sync.getPlayer().openContainer == sync.getContainer();
    }

    private static void addReadOnly(final ModularPanel panel, final ViewSync<?> view, final int index, final int x,
        final int y) {
        final boolean retained = index >= 16;
        final ItemDrawable icon = new ItemDrawable();
        final FluidDrawable fluidIcon = new FluidDrawable();
        panel.child(
            new Widget<>().name("stock_" + index)
                .size(18)
                .pos(x, y)
                .background(MachineGuiTheme.SLOT, icon, fluidIcon)
                .onUpdateListener(widget -> {
                    final DisplayIcon display = view.icons[index];
                    icon.setItem(display == null ? null : display.item);
                    fluidIcon.setFluid(display == null ? null : display.fluid);
                })
                .setEnabledIf(widget -> view.showRetained == retained)
                .tooltipDynamic(tooltip -> {
                    final DisplayIcon stack = view.icons[index];
                    final boolean inactive = !retained && index >= view.partitions;
                    tooltip.addLine(stack == null ? view.text(inactive ? "disabled" : "empty") : stack.name());
                    if (stack != null) {
                        tooltip.addLine(view.text("quantity", view.quantities[index]));
                        if (!retained) tooltip.addLine(view.text("quota", view.quota));
                        if (!retained && view.quantities[index] >= view.quota) tooltip.addLine(view.text("over_quota"));
                        if (inactive) tooltip.addLine(view.text("legacy"));
                    }
                }));
        panel.child(
            MachineGuiTheme.label(IKey.dynamic(() -> view.quantityLabel(index)), MachineGuiTheme.MUTED)
                .color(() -> !retained && index >= view.partitions ? MachineGuiTheme.WARNING : MachineGuiTheme.MUTED)
                .alignment(Alignment.TopCenter)
                .size(25, 6)
                .scale(0.65f)
                .pos(x - 3, y + 18)
                .setEnabledIf(widget -> view.showRetained == retained));
    }

    /** S2C only, <=32 single-item icons, no stock editing endpoint and no full emergency/card-NBT synchronization. */
    private static final class ViewSync<K> extends SyncHandler<ViewSync<K>> {

        private final DistributedOutputHost<K> bus;
        private final PanelSyncManager panel;
        private final DisplayIcon[] icons = new DisplayIcon[32];
        private final Object[] iconIdentities = new Object[32];
        private final Function<K, DisplayIcon> iconsFactory;
        private final boolean fluid;
        private final String prefix;
        private final long[] quantities = new long[32];
        private final String[] shortQuantities = new String[32];
        private String shortTotal = "0";
        private String shortCapacity = "0";
        private boolean showRetained;
        private String total = "0";
        private String emergencyTotal = "0";
        private String fault = "";
        private long capacity;
        private long quota;
        private int partitions = 4;
        private int emergencyCount;
        private int page;
        private int pages = 1;
        private int ticks;
        private long lastCache = -1;
        private long lastConfig = -1;
        private boolean force = true;
        private boolean active;
        private boolean powered;
        private boolean booting;
        private boolean validCard = true;

        private ViewSync(final DistributedOutputHost<K> bus, final PanelSyncManager panel, final boolean fluid,
            final Function<K, DisplayIcon> factory) {
            this.bus = bus;
            this.panel = panel;
            this.fluid = fluid;
            this.iconsFactory = factory;
            this.prefix = "gtnhmelogisticsenhancement." + (fluid ? "hatch." : "bus.");
        }

        private String text(final String key, final Object... args) {
            return StatCollector.translateToLocalFormatted(this.prefix + key, args);
        }

        private String status() {
            if (!this.fault.isEmpty() || !this.validCard)
                return StatCollector.translateToLocal("gtnhmelogisticsenhancement.output.attention");
            if (this.powered && !this.active && !this.booting)
                return StatCollector.translateToLocal("gtnhmelogisticsenhancement.output.waiting");
            return DistributedOutputText.network(this.active, this.powered, this.booting);
        }

        private String quantityLabel(final int index) {
            if (this.quantities[index] != 0) return this.shortQuantities[index];
            return index < 16 && index >= this.partitions ? "-" : "";
        }

        private void movePage(final int delta) {
            // InteractionSyncHandler also invokes the callback on the client. Never edit machine state there.
            if (this.panel.isClient()) return;
            this.page = Math.max(
                0,
                Math.min(
                    Math.max(
                        0,
                        (this.bus.state()
                            .store()
                            .emergencyIdentityCount() - 1) / 16),
                    this.page + delta));
            this.force = true;
        }

        @Override
        public void detectAndSendChanges(final boolean init) {
            if (!init && !this.force && ++this.ticks < 10) return;
            this.ticks = 0;
            if (!authorized(this.bus, this.panel)) return;
            final PartitionStore<K> store = this.bus.state()
                .store();
            final boolean active = this.bus.isActive(), powered = this.bus.isPowered(), booting = this.bus.isBooting();
            final String fault = this.bus.diagnostic();
            if (!init && !this.force
                && this.lastCache == store.cacheVersion()
                && this.lastConfig == store.configurationVersion()
                && this.active == active
                && this.powered == powered
                && this.booting == booting
                && this.fault.equals(fault)) return;
            this.active = active;
            this.powered = powered;
            this.booting = booting;
            this.validCard = this.bus.state()
                .validCard();
            this.fault = fault;
            this.lastCache = store.cacheVersion();
            this.lastConfig = store.configurationVersion();
            this.partitions = store.partitions();
            this.capacity = store.capacity();
            this.quota = store.quota();
            this.total = store.totalQuantity()
                .toString();
            this.emergencyTotal = store.emergencyQuantity()
                .toString();
            this.emergencyCount = store.emergencyIdentityCount();
            this.pages = Math.max(1, (this.emergencyCount - 1) / 16 + 1);
            this.page = Math.min(this.page, this.pages - 1);
            this.refreshIcons(store);
            this.force = false;
            this.syncToClient(0, buffer -> {
                buffer.writeInt(this.partitions);
                buffer.writeLong(this.capacity);
                buffer.writeLong(this.quota);
                buffer.writeStringToBuffer(this.total);
                buffer.writeStringToBuffer(this.emergencyTotal);
                buffer.writeStringToBuffer(this.fault);
                buffer.writeInt(this.emergencyCount);
                buffer.writeInt(this.page);
                buffer.writeInt(this.pages);
                buffer.writeBoolean(this.active);
                buffer.writeBoolean(this.powered);
                buffer.writeBoolean(this.booting);
                buffer.writeBoolean(this.validCard);
                for (int index = 0; index < 32; index++) {
                    DisplayIcon.write(buffer, this.icons[index], this.fluid);
                    buffer.writeLong(this.quantities[index]);
                }
            });
        }

        /** Fixed-size view reuse only. Quantity changes do not require recopying identity NBT. */
        private void refreshIcons(final PartitionStore<K> store) {
            Arrays.fill(this.quantities, 0);
            for (final PartitionStore.Entry<K> entry : store.normalEntries()) this.setIcon(entry.slot, entry);
            final List<PartitionStore.Entry<K>> emergency = store.emergencyPage(this.page * 16, 16);
            for (int index = 0; index < emergency.size(); index++) this.setIcon(16 + index, emergency.get(index));
            for (int index = 0; index < this.icons.length; index++) {
                if (this.quantities[index] == 0) {
                    this.icons[index] = null;
                    this.iconIdentities[index] = null;
                }
            }
        }

        private void setIcon(final int index, final PartitionStore.Entry<K> entry) {
            if (!entry.identity.equals(this.iconIdentities[index])) {
                this.icons[index] = this.iconsFactory.apply(entry.identity);
                this.iconIdentities[index] = entry.identity;
            }
            this.quantities[index] = entry.quantity;
        }

        @Override
        public void readOnClient(final int id, final PacketBuffer buffer) throws IOException {
            this.partitions = buffer.readInt();
            this.capacity = buffer.readLong();
            this.quota = buffer.readLong();
            this.total = buffer.readStringFromBuffer(64);
            this.emergencyTotal = buffer.readStringFromBuffer(64);
            this.shortTotal = CompactAmount.format(new BigInteger(this.total), 1);
            this.shortCapacity = CompactAmount.format(this.capacity);
            this.fault = buffer.readStringFromBuffer(128);
            this.emergencyCount = buffer.readInt();
            this.page = buffer.readInt();
            this.pages = buffer.readInt();
            this.active = buffer.readBoolean();
            this.powered = buffer.readBoolean();
            this.booting = buffer.readBoolean();
            this.validCard = buffer.readBoolean();
            for (int index = 0; index < 32; index++) {
                this.icons[index] = DisplayIcon.read(buffer, this.fluid);
                final long quantity = buffer.readLong();
                if (quantity != this.quantities[index]) {
                    this.quantities[index] = quantity;
                    this.shortQuantities[index] = CompactAmount.format(quantity);
                }
            }
        }

        @Override
        public void readOnServer(final int id, final PacketBuffer buffer) throws IOException {
            throw new IOException("Partition stock is read only");
        }
    }

    /** Display-only copies. Neither icon is an actual output slot/tank or a second inventory. */
    public static final class DisplayIcon {

        private final ItemStack item;
        private final FluidStack fluid;

        private DisplayIcon(final ItemStack item, final FluidStack fluid) {
            this.item = item;
            this.fluid = fluid;
        }

        public static DisplayIcon item(final ItemStack original) {
            final ItemStack icon = original.copy();
            icon.stackSize = 1;
            if (oversized(icon.getTagCompound())) icon.setTagCompound(null);
            return new DisplayIcon(icon, null);
        }

        public static DisplayIcon fluid(final FluidStack original) {
            final FluidStack icon = original.copy();
            icon.amount = 1;
            if (oversized(icon.tag)) icon.tag = null;
            return new DisplayIcon(null, icon);
        }

        private static boolean oversized(final NBTTagCompound tag) {
            try {
                return tag != null && CompressedStreamTools.compress(tag).length > 1024;
            } catch (IOException invalid) {
                return true;
            }
        }

        private String name() {
            return this.item == null ? this.fluid.getLocalizedName() : this.item.getDisplayName();
        }

        private static void write(final PacketBuffer buffer, final DisplayIcon icon, final boolean fluid)
            throws IOException {
            if (fluid)
                buffer.writeNBTTagCompoundToBuffer(icon == null ? null : icon.fluid.writeToNBT(new NBTTagCompound()));
            else buffer.writeItemStackToBuffer(icon == null ? null : icon.item);
        }

        private static DisplayIcon read(final PacketBuffer buffer, final boolean fluid) throws IOException {
            if (fluid) {
                final NBTTagCompound tag = buffer.readNBTTagCompoundFromBuffer();
                final FluidStack icon = tag == null ? null : FluidStack.loadFluidStackFromNBT(tag);
                return icon == null ? null : new DisplayIcon(null, icon);
            }
            final ItemStack icon = buffer.readItemStackFromBuffer();
            return icon == null ? null : new DisplayIcon(icon, null);
        }
    }
}
