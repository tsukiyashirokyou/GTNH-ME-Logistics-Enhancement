package com.kyou.gtnhmelogisticsenhancement.energy;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.cleanroommc.modularui.api.IGuiHolder;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.factory.AbstractUIFactory;
import com.cleanroommc.modularui.factory.GuiManager;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.value.sync.StringSyncValue;
import com.kyou.gtnhmelogisticsenhancement.GTNHMELogisticsEnhancementMod;
import com.kyou.gtnhmelogisticsenhancement.gui.CompactAmount;
import com.kyou.gtnhmelogisticsenhancement.gui.MachineGuiTheme;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.me.helpers.IGridProxyable;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;

/** Device-local, permission-checked, server-authoritative MUI2 telemetry. */
public final class MEEnergyMonitorGui extends AbstractUIFactory<PosGuiData> {

    private static final MEEnergyMonitorGui FACTORY = new MEEnergyMonitorGui();
    private static final String PREFIX = "gtnhmelogisticsenhancement.monitor.";
    private static boolean registered;

    private MEEnergyMonitorGui() {
        super("gtnhme:eu_monitor");
    }

    public static void init() {
        if (!registered) {
            GuiManager.registerFactory(FACTORY);
            registered = true;
        }
    }

    public static boolean open(final EntityPlayer player, final int x, final int y, final int z) {
        final PosGuiData data = new PosGuiData(player, x, y, z);
        if (!(player instanceof EntityPlayerMP) || networkDevice(data) == null) return false;
        GuiManager.open(FACTORY, data, (EntityPlayerMP) player);
        return true;
    }

    /** Check range and loaded chunks before any tile lookup, including crafted factory-open requests. */
    static TileEntity networkDevice(final PosGuiData data) {
        final EntityPlayer player = data.getPlayer();
        final ItemStack held = player.getHeldItem();
        if (data.getWorld().isRemote || player.isDead
            || data.getSquaredDistance(player) > 64
            || held == null
            || held.getItem() != GTNHMELogisticsEnhancementMod.meEnergyMonitor
            || data.getY() < 0
            || data.getY() >= data.getWorld()
                .getHeight()
            || !data.getWorld()
                .getChunkProvider()
                .chunkExists(data.getX() >> 4, data.getZ() >> 4))
            return null;
        final TileEntity tile = data.getTileEntity();
        if (!isNetworkDevice(tile)) return null;
        final IGridNode node = node(tile);
        if (node == null || node.getGrid() == null) return null;
        final ISecurityGrid security = node.getGrid()
            .getCache(ISecurityGrid.class);
        return security != null && security.hasPermission(player, SecurityPermissions.BUILD) ? tile : null;
    }

    /** Client-safe host recognition; never asks for a node or a Grid. */
    public static boolean isNetworkDevice(final TileEntity tile) {
        if (tile == null || tile.isInvalid()) return false;
        // Every native GT base tile exposes the AE interfaces, even ordinary non-ME machines.
        if (tile instanceof IGregTechTileEntity && tile instanceof IGridProxyable)
            return ((IGridProxyable) tile).getProxy() != null;
        return tile instanceof IActionHost || tile instanceof IGridHost || tile instanceof IPartHost;
    }

    /** Resolve the device's primary network with bounded local lookups, never a Grid traversal. */
    static IGridNode node(final TileEntity tile) {
        if (tile instanceof IActionHost) {
            final IGridNode node = ((IActionHost) tile).getActionableNode();
            if (node != null) return node;
        }
        if (tile instanceof IPartHost) {
            final IPartHost host = (IPartHost) tile;
            IGridNode node = partNode(host.getPart(ForgeDirection.UNKNOWN));
            if (node != null) return node;
            for (final ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                node = partNode(host.getPart(side));
                if (node != null) return node;
            }
        }
        if (tile instanceof IGridHost) {
            final IGridHost host = (IGridHost) tile;
            IGridNode node = host.getGridNode(ForgeDirection.UNKNOWN);
            if (node != null) return node;
            for (final ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                node = host.getGridNode(side);
                if (node != null) return node;
            }
        }
        return null;
    }

    private static IGridNode partNode(final IPart part) {
        return part == null ? null : part.getGridNode();
    }

    @Override
    public IGuiHolder<PosGuiData> getGuiHolder(final PosGuiData data) {
        return MEEnergyMonitorGui::build;
    }

    @Override
    public boolean canInteractWith(final EntityPlayer player, final PosGuiData data) {
        return player == data.getPlayer() && networkDevice(data) != null;
    }

    @Override
    public void writeGuiData(final PosGuiData data, final PacketBuffer buffer) {
        buffer.writeVarIntToBuffer(data.getX());
        buffer.writeVarIntToBuffer(data.getY());
        buffer.writeVarIntToBuffer(data.getZ());
    }

    @Override
    public PosGuiData readGuiData(final EntityPlayer player, final PacketBuffer buffer) {
        return new PosGuiData(
            player,
            buffer.readVarIntFromBuffer(),
            buffer.readVarIntFromBuffer(),
            buffer.readVarIntFromBuffer());
    }

    private static ModularPanel build(final PosGuiData data, final PanelSyncManager sync, final UISettings settings) {
        final Session session = sync.isClient() ? null : new Session(data);
        settings.canInteractWith(player -> sync.isClient() || player == data.getPlayer() && session.valid());
        if (session != null) {
            sync.addOpenListener(player -> session.start());
            sync.addCloseListener(player -> session.close());
            sync.onServerTick(() -> { if (!session.valid()) session.close(); });
        }
        final int[] selection = { 0 };
        final IntSyncValue color = new IntSyncValue(
            () -> selection[0],
            value -> { if (value >= 0 && value < 17 && (sync.isClient() || session.valid())) selection[0] = value; })
                .allowC2S();
        sync.syncValue("color", color);
        final IntSyncValue status = new IntSyncValue(() -> {
            final MEEnergyMonitor monitor = session == null ? null : session.monitor();
            if (monitor == null || monitor.flowEnd() < 0) return 0;
            if (monitor.stockStart() < 0) return 1;
            return monitor.updating() ? 2 : 3;
        });
        sync.syncValue("status", status);
        final ModularPanel panel = MachineGuiTheme.panel("meEUMonitor", 274, 162, IKey.lang(PREFIX + "name"));
        panel.child(
            MEEnergyMonitorColorSelector.button(panel, color)
                .size(120, 17)
                .pos(8, 26));
        panel.child(
            MachineGuiTheme
                .label(
                    IKey.dynamic(
                        () -> text(
                            status.getIntValue() == 0 ? "warming"
                                : status.getIntValue() == 1 ? "no_sample"
                                    : status.getIntValue() == 2 ? "pending" : "ready")),
                    MachineGuiTheme.MUTED)
                .alignment(Alignment.CenterRight)
                .size(133, 17)
                .pos(133, 26));
        final StringSyncValue value = new StringSyncValue(() -> {
            final MEEnergyMonitor monitor = session == null ? null : session.monitor();
            return monitor == null ? "" : monitor.encodedRow(selection[0]);
        });
        sync.syncValue("group", value);
        for (int section = 0; section < 3; section++) {
            final int metric = section;
            final int y = metric == 0 ? 48 : 91 + (metric - 1) * 33;
            panel.child(MachineGuiTheme.surface(8, y, 258, metric == 0 ? 40 : 30, MachineGuiTheme.SURFACE));
            panel.child(
                MachineGuiTheme.label(IKey.lang(PREFIX + "heading." + metric), MachineGuiTheme.MUTED)
                    .pos(13, y + 4));
            final Display display = new Display();
            panel.child(
                MachineGuiTheme
                    .label(IKey.dynamic(() -> display.line(value.getStringValue(), metric)), MachineGuiTheme.TEXT)
                    .pos(13, y + 17)
                    .maxWidth(247)
                    .tooltipDynamic(tooltip -> {
                        final MEEnergyMonitorRow row = display.read(value.getStringValue());
                        final int start = metric == 0 ? 7 : metric == 1 ? 0 : 4;
                        final int end = metric == 0 ? 9 : metric == 1 ? 4 : 7;
                        for (int amount = start; amount < end; amount++)
                            tooltip.addLine(text("amount." + amount, row.amount(amount)));
                        if (metric == 0) {
                            tooltip.addLine(
                                text(
                                    "loss",
                                    row.amount(7)
                                        .subtract(row.amount(8))));
                            tooltip.addLine(text("note"));
                        }
                    }));
            if (metric == 0) panel.child(MachineGuiTheme.label(IKey.dynamic(() -> {
                final MEEnergyMonitorRow row = display.read(value.getStringValue());
                return text("counts", row.onlineSources(), row.sources(), row.onlineTargets(), row.targets());
            }), MachineGuiTheme.MUTED)
                .pos(13, y + 28)
                .scale(0.8f)
                .maxWidth(247));
        }
        return panel;
    }

    private static String line(final MEEnergyMonitorRow row, final int page) {
        if (page == 1) return text(
            "row.stock",
            CompactAmount.format(row.amount(0), 1),
            CompactAmount.format(row.amount(1), 1),
            CompactAmount.format(row.amount(2), 1),
            CompactAmount.format(row.amount(3), 1));
        if (page == 2) return text(
            "row.limit",
            CompactAmount.format(row.amount(4), 1),
            CompactAmount.format(row.amount(5), 1),
            CompactAmount.format(row.amount(6), 1));
        return text(
            "row.flow",
            CompactAmount.format(row.amount(7), 20),
            CompactAmount.format(row.amount(8), 20),
            CompactAmount.format(
                row.amount(7)
                    .subtract(row.amount(8)),
                20));
    }

    private static String text(final String key, final Object... args) {
        return StatCollector.translateToLocalFormatted(PREFIX + key, args);
    }

    private static final class Display {

        private String encoded;
        private MEEnergyMonitorRow row = MEEnergyMonitorRow.EMPTY;
        private int page = -1;
        private String line;

        String line(final String value, final int selectedPage) {
            if (this.line == null || this.page != selectedPage || !java.util.Objects.equals(this.encoded, value)) {
                this.line = MEEnergyMonitorGui.line(read(value), selectedPage);
                this.page = selectedPage;
            }
            return this.line;
        }

        MEEnergyMonitorRow read(final String value) {
            if (!java.util.Objects.equals(this.encoded, value)) {
                this.encoded = value;
                this.row = MEEnergyMonitorRow.decode(value);
                this.line = null;
            }
            return this.row;
        }
    }

    private static final class Session {

        private final PosGuiData data;
        private final World world;
        private final TileEntity tile;
        private final IGridNode node;
        private final IGrid grid;
        private final MEEnergyGridCache cache;
        private MEEnergyMonitor.Watch watch;
        private boolean closed;

        Session(final PosGuiData data) {
            this.data = data;
            this.world = data.getWorld();
            this.tile = networkDevice(data);
            this.node = this.tile == null ? null : node(this.tile);
            this.grid = this.node == null ? null : this.node.getGrid();
            final IMEEnergyGrid energy = this.grid == null ? null : this.grid.getCache(IMEEnergyGrid.class);
            this.cache = energy instanceof MEEnergyGridCache ? (MEEnergyGridCache) energy : null;
        }

        boolean valid() {
            return !this.closed && this.data.getPlayer().worldObj == this.world
                && this.cache != null
                && networkDevice(this.data) == this.tile
                && node(this.tile) == this.node
                && this.node.getGrid() == this.grid
                && this.grid.getCache(IMEEnergyGrid.class) == this.cache
                && (this.watch == null || this.watch.touch());
        }

        void start() {
            if (valid() && this.watch == null) this.watch = this.cache.watch();
        }

        MEEnergyMonitor monitor() {
            return this.closed || this.watch == null ? null : this.watch.monitor();
        }

        void close() {
            this.closed = true;
            if (this.watch != null) this.watch.close();
        }
    }
}
