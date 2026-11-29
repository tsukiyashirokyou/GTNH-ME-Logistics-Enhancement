package com.kyou.gtnhmelogisticsenhancement.energy;

import static org.junit.Assert.*;

import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.IChatComponent;
import net.minecraft.world.World;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.util.ForgeDirection;

import com.cleanroommc.modularui.api.UIFactory;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.factory.GuiManager;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.value.IntValue;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.kyou.gtnhmelogisticsenhancement.GTNHMELogisticsEnhancementMod;
import com.kyou.gtnhmelogisticsenhancement.energy.MEEnergySpec.Role;
import com.kyou.gtnhmelogisticsenhancement.item.ItemMEEnergyMonitor;
import com.mojang.authlib.GameProfile;

import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.parts.IPart;
import appeng.api.util.AECableType;
import appeng.me.helpers.AENetworkProxy;
import appeng.me.helpers.IGridProxyable;
import appeng.tile.networking.TileCableBus;
import gregtech.api.enums.ItemList;
import gregtech.api.enums.Textures;
import gregtech.api.interfaces.ITexture;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Real native EU fields and production scheduler; controlled AE availability forbids whole-Grid scans. */
public class MEEnergyMonitorFixture extends MEEnergyAENetworkFixture {

    public static void registries() throws Exception {
        MEEnergyAENetworkFixture.registries();
        // The native palette needs its solvent display item, without running GT's item lifecycle.
        if (!ItemList.Spray_Color_Remover.hasBeenSet())
            ItemList.Spray_Color_Remover.set(new ItemStack(Items.water_bucket));
    }

    @SuppressWarnings("unchecked")
    public void networkDeviceSessionsEnforceSecurityIdentityAndNeverLoadChunks() throws Exception {
        final Frame frame = new Frame();
        final FakeNode connected = frame.add(hatch(Role.DYNAMO, 5, 4), 0);
        frame.cache.onUpdateTick();
        final MonitorWorld world = new MonitorWorld();
        final TileEntity controller = (TileEntity) Class.forName("appeng.tile.networking.TileController")
            .getDeclaredConstructor()
            .newInstance();
        controller.setWorldObj(world);
        field(AENetworkProxy.class, "node").set(((IGridProxyable) controller).getProxy(), connected.node);
        world.tile = controller;
        final MonitorPlayer player = new MonitorPlayer(world);
        GTNHMELogisticsEnhancementMod.meEnergyMonitor = new ItemMEEnergyMonitor();
        player.inventory.mainInventory[0] = new ItemStack(GTNHMELogisticsEnhancementMod.meEnergyMonitor);
        MEEnergyMonitorGui.init();
        final UIFactory<PosGuiData> factory = (UIFactory<PosGuiData>) GuiManager.getFactory("gtnhme:eu_monitor");
        final PosGuiData data = new PosGuiData(player, 0, 0, 0);
        assertSame(controller, MEEnergyMonitorGui.networkDevice(data));
        final UISettings settings = new UISettings();
        final PanelSyncManager sync = new PanelSyncManager(new ModularSyncManager(false), true);
        factory.createPanel(data, sync, settings);
        assertTrue(settings.canPlayerInteractWithUI(player));
        frame.buildPermission = false;
        assertFalse(settings.canPlayerInteractWithUI(player));
        frame.buildPermission = true;
        assertTrue(settings.canPlayerInteractWithUI(player));
        player.inventory.mainInventory[0] = null;
        assertFalse(settings.canPlayerInteractWithUI(player));
        player.inventory.mainInventory[0] = new ItemStack(GTNHMELogisticsEnhancementMod.meEnergyMonitor);
        world.loaded = false;
        final int reads = world.tileReads;
        assertNull(MEEnergyMonitorGui.networkDevice(data));
        assertEquals(reads, world.tileReads);
        world.loaded = true;
        player.setPosition(100, 0, 0);
        assertNull(MEEnergyMonitorGui.networkDevice(data));
        assertEquals(reads, world.tileReads);
        player.setPosition(0.5, 0.5, 0.5);
        assertNull(MEEnergyMonitorGui.networkDevice(new PosGuiData(player, 0, -1, 0)));
        assertNull(MEEnergyMonitorGui.networkDevice(new PosGuiData(player, 0, world.getHeight(), 0)));
        player.isDead = true;
        assertNull(MEEnergyMonitorGui.networkDevice(data));
        player.isDead = false;
        assertEquals(reads, world.tileReads);
        final FakeNode replacement = frame.add(hatch(Role.ENERGY, 5, 4), 0);
        field(AENetworkProxy.class, "node").set(((IGridProxyable) controller).getProxy(), replacement.node);
        assertFalse(
            "A replacement primary node cannot inherit a viewing session",
            settings.canPlayerInteractWithUI(player));
        field(AENetworkProxy.class, "node").set(((IGridProxyable) controller).getProxy(), connected.node);
        final Frame other = new Frame();
        connected.frame = other;
        assertFalse(
            "A node moved to another grid cannot retain a viewing session",
            settings.canPlayerInteractWithUI(player));
        connected.frame = frame;
        final MEEnergyGridCache previousCache = frame.cache;
        frame.cache = new MEEnergyGridCache(frame.grid);
        assertFalse("A replaced grid cache cannot retain a viewing session", settings.canPlayerInteractWithUI(player));
        frame.cache = previousCache;
        // A different tile at the same position cannot inherit the old viewing session.
        world.tile = (TileEntity) Class.forName("appeng.tile.networking.TileController")
            .getDeclaredConstructor()
            .newInstance();
        world.tile.setWorldObj(world);
        field(AENetworkProxy.class, "node").set(((IGridProxyable) world.tile).getProxy(), connected.node);
        assertFalse(settings.canPlayerInteractWithUI(player));
        world.tile = controller;
        player.worldObj = new MonitorWorld();
        assertFalse(settings.canPlayerInteractWithUI(player));
        // Client construction never requests server security or an AE node.
        final UISettings client = new UISettings();
        factory.createPanel(data, new PanelSyncManager(new ModularSyncManager(true), true), client);
        assertTrue(client.canPlayerInteractWithUI(player));
    }

    public void nativeAndSidedNetworkDevicesResolvePrimaryNodesWithoutCrossingSecurity() throws Exception {
        final Frame frame = new Frame(), other = new Frame();
        final FakeNode connected = frame.add(hatch(Role.DYNAMO, 5, 4), 0);
        final FakeNode alternate = other.add(hatch(Role.ENERGY, 5, 4), 0);
        final MonitorWorld world = new MonitorWorld();
        final MonitorPlayer player = monitorPlayer(world);
        final PosGuiData data = new PosGuiData(player, 0, 0, 0);
        for (final String type : new String[] { "appeng.tile.networking.TileController",
            "appeng.tile.storage.TileDrive" }) {
            final TileEntity device = (TileEntity) Class.forName(type)
                .getDeclaredConstructor()
                .newInstance();
            device.setWorldObj(world);
            field(AENetworkProxy.class, "node").set(((IGridProxyable) device).getProxy(), connected.node);
            world.tile = device;
            assertTrue(MEEnergyMonitorGui.isNetworkDevice(device));
            assertSame(connected.node, MEEnergyMonitorGui.node(device));
            assertSame(device, MEEnergyMonitorGui.networkDevice(data));
            field(AENetworkProxy.class, "node").set(((IGridProxyable) device).getProxy(), null);
            assertNull(MEEnergyMonitorGui.networkDevice(data));
        }
        final TileEntity nativeBase = (TileEntity) connected.host.machine()
            .getBaseMetaTileEntity();
        nativeBase.setWorldObj(world);
        world.tile = nativeBase;
        assertTrue("GT AE proxies remain valid anchors", MEEnergyMonitorGui.isNetworkDevice(nativeBase));
        assertSame(connected.node, MEEnergyMonitorGui.node(nativeBase));
        assertSame(nativeBase, MEEnergyMonitorGui.networkDevice(data));
        assertFalse(
            "Ordinary GT machines must fall through",
            MEEnergyMonitorGui.isNetworkDevice(new BaseMetaTileEntity()));
        assertFalse(MEEnergyMonitorGui.isNetworkDevice(new TileEntity()));
        assertFalse(MEEnergyMonitorGui.isNetworkDevice(null));

        final SidedNetworkTile sided = new SidedNetworkTile();
        sided.sideNode = connected.node;
        sided.setWorldObj(world);
        world.tile = sided;
        assertSame(connected.node, MEEnergyMonitorGui.node(sided));
        assertTrue("Only a bounded face lookup is needed", sided.queries <= 7);
        assertSame(sided, MEEnergyMonitorGui.networkDevice(data));
        sided.sideNode = (IGridNode) Proxy.newProxyInstance(
            IGridNode.class.getClassLoader(),
            new Class<?>[] { IGridNode.class },
            (proxy, method, args) -> {
                if (method.getName()
                    .equals("getGrid")) return null;
                throw new AssertionError("Unexpected disconnected-node query: " + method.getName());
            });
        assertNull(MEEnergyMonitorGui.networkDevice(data));

        final PrimaryNetworkTile bridge = new PrimaryNetworkTile();
        bridge.primary = connected.node;
        bridge.sideNode = alternate.node;
        bridge.setWorldObj(world);
        world.tile = bridge;
        frame.buildPermission = false;
        assertNull(
            "Denied primary security cannot fall through to a different grid",
            MEEnergyMonitorGui.networkDevice(data));
        assertEquals(0, other.securityQueries);
        assertEquals(0, bridge.queries);
        frame.buildPermission = true;

        final PartsNetworkTile parts = new PartsNetworkTile();
        parts.setWorldObj(world);
        parts.center = part(connected.node);
        parts.side = part(alternate.node);
        world.tile = parts;
        assertSame(connected.node, MEEnergyMonitorGui.node(parts));
        assertSame(parts, MEEnergyMonitorGui.networkDevice(data));
        frame.buildPermission = false;
        assertNull(MEEnergyMonitorGui.networkDevice(data));
        assertEquals("Other part networks must never bypass the center's security", 0, other.securityQueries);
        frame.buildPermission = true;
        parts.center = null;
        assertSame(alternate.node, MEEnergyMonitorGui.node(parts));
        assertSame(parts, MEEnergyMonitorGui.networkDevice(data));
    }

    public void monitorItemFallsThroughOnClientAndOrdinaryTilesWithoutLoadingChunks() throws Exception {
        final MonitorWorld world = new MonitorWorld();
        final MonitorPlayer player = monitorPlayer(world);
        final ItemStack stack = player.getHeldItem();
        final ItemMEEnergyMonitor item = (ItemMEEnergyMonitor) stack.getItem();
        final SidedNetworkTile network = new SidedNetworkTile();
        network.setWorldObj(world);
        world.tile = network;
        field(World.class, "isRemote").setBoolean(world, true);
        assertFalse(item.onItemUseFirst(stack, player, world, 0, 0, 0, 0, 0, 0, 0));
        assertEquals(0, world.tileReads);
        assertEquals(0, world.chunkChecks);
        assertTrue(item.onItemUse(stack, player, world, 0, 0, 0, 0, 0, 0, 0));
        assertEquals("Client dispatch recognizes a network device without resolving its AE node", 0, network.queries);
        world.tileReads = 0;
        field(World.class, "isRemote").setBoolean(world, false);
        world.loaded = false;
        assertFalse(item.onItemUseFirst(stack, player, world, 0, 0, 0, 0, 0, 0, 0));
        assertEquals(0, world.tileReads);
        world.loaded = true;
        world.tile = new TileEntity();
        assertFalse(item.onItemUseFirst(stack, player, world, 0, 0, 0, 0, 0, 0, 0));
        world.tile = new BaseMetaTileEntity();
        assertFalse(item.onItemUseFirst(stack, player, world, 0, 0, 0, 0, 0, 0, 0));
        world.tile = network;
        assertTrue(
            "A network device consumes the server interaction even if opening is denied",
            item.onItemUseFirst(stack, player, world, 0, 0, 0, 0, 0, 0, 0));
        assertEquals(1, player.messages);
        assertEquals("A non-MP test player cannot trigger server GUI node resolution", 0, network.queries);
    }

    @SuppressWarnings("unchecked")
    public void colorFilterRejectsOutOfRangeAndStaleServerUpdates() throws Exception {
        final Frame frame = new Frame();
        final FakeNode connected = frame.add(hatch(Role.DYNAMO, 5, 4), 0);
        final MonitorWorld world = new MonitorWorld();
        final MonitorPlayer player = monitorPlayer(world);
        final PrimaryNetworkTile tile = new PrimaryNetworkTile();
        tile.primary = connected.node;
        tile.setWorldObj(world);
        world.tile = tile;
        MEEnergyMonitorGui.init();
        final UIFactory<PosGuiData> factory = (UIFactory<PosGuiData>) GuiManager.getFactory("gtnhme:eu_monitor");
        final PanelSyncManager sync = new PanelSyncManager(new ModularSyncManager(false), true);
        factory.createPanel(new PosGuiData(player, 0, 0, 0), sync, new UISettings());
        final IntSyncValue color = (IntSyncValue) sync.findSyncHandlerNullable("color", 0);
        assertNotNull(color);
        color.setIntValue(16, true, false);
        color.updateCacheFromSource(true);
        assertEquals(16, color.getIntValue());
        for (final int invalid : new int[] { -1, 17, Integer.MAX_VALUE, Integer.MIN_VALUE }) {
            color.setIntValue(invalid, true, false);
            color.updateCacheFromSource(true);
            assertEquals("Malformed filters cannot select an invalid telemetry row", 16, color.getIntValue());
        }
        frame.buildPermission = false;
        color.setIntValue(1, true, false);
        color.updateCacheFromSource(true);
        assertEquals("Revoked sessions cannot change the server filter", 16, color.getIntValue());
    }

    public void nativeSprayPaletteDirectlySelectsEveryColorAndDefault() {
        assertEquals(16, MEEnergyMonitorColorSelector.toChoice(0));
        assertEquals(0, MEEnergyMonitorColorSelector.toChoice(1));
        assertEquals(15, MEEnergyMonitorColorSelector.toChoice(16));
        for (int choice = 0; choice < 17; choice++) {
            final int group = choice == 16 ? 0 : choice + 1;
            assertEquals(group, MEEnergyMonitorColorSelector.toColor(choice));
            assertEquals(choice, MEEnergyMonitorColorSelector.toChoice(group));
        }
        assertThrows(IllegalArgumentException.class, () -> MEEnergyMonitorColorSelector.toChoice(-1));
        assertThrows(IllegalArgumentException.class, () -> MEEnergyMonitorColorSelector.toChoice(17));
        assertThrows(IllegalArgumentException.class, () -> MEEnergyMonitorColorSelector.toColor(-1));
        assertThrows(IllegalArgumentException.class, () -> MEEnergyMonitorColorSelector.toColor(17));
        final IntValue color = new IntValue(0);
        final ModularPanel popup = MEEnergyMonitorColorSelector.popup(color);
        final java.util.Map<String, ButtonWidget<?>> choices = new java.util.HashMap<>();
        final java.util.ArrayDeque<IWidget> queue = new java.util.ArrayDeque<>();
        queue.add(popup);
        while (!queue.isEmpty()) {
            final IWidget widget = queue.remove();
            if (widget instanceof ButtonWidget && widget.getName() != null
                && widget.getName()
                    .matches("meEnergyColor[0-9]+"))
                assertNull(choices.put(widget.getName(), (ButtonWidget<?>) widget));
            queue.addAll(widget.getChildren());
        }
        assertEquals("The native selector exposes all 16 dye choices and the remover", 17, choices.size());
        for (int group = 16; group >= 0; group--) {
            final ButtonWidget<?> choice = choices.get("meEnergyColor" + group);
            assertNotNull(choice);
            choice.playClickSound(false);
            final int previous = color.getIntValue();
            choice.onMousePressed(1);
            assertEquals(previous, color.getIntValue());
            choice.onMousePressed(0);
            assertEquals("One click selects the requested group without cycling", group, color.getIntValue());
        }
    }

    private static MonitorPlayer monitorPlayer(final MonitorWorld world) {
        GTNHMELogisticsEnhancementMod.meEnergyMonitor = new ItemMEEnergyMonitor();
        final MonitorPlayer player = new MonitorPlayer(world);
        player.inventory.mainInventory[0] = new ItemStack(GTNHMELogisticsEnhancementMod.meEnergyMonitor);
        return player;
    }

    private static IPart part(final IGridNode node) {
        return (IPart) Proxy
            .newProxyInstance(IPart.class.getClassLoader(), new Class<?>[] { IPart.class }, (proxy, method, args) -> {
                if (method.getName()
                    .equals("getGridNode")) return node;
                throw new AssertionError("Monitor must use only the part's primary/internal node: " + method.getName());
            });
    }

    private static class SidedNetworkTile extends TileEntity implements IGridHost {

        IGridNode sideNode;
        int queries;

        @Override
        public IGridNode getGridNode(final ForgeDirection side) {
            this.queries++;
            return side == ForgeDirection.WEST ? this.sideNode : null;
        }

        @Override
        public AECableType getCableConnectionType(final ForgeDirection side) {
            return AECableType.SMART;
        }

        @Override
        public void securityBreak() {
            throw new AssertionError("Read-only monitor cannot break security");
        }
    }

    private static final class PrimaryNetworkTile extends SidedNetworkTile implements IActionHost {

        IGridNode primary;

        @Override
        public IGridNode getActionableNode() {
            return this.primary;
        }
    }

    private static final class PartsNetworkTile extends TileCableBus {

        IPart center, side;

        @Override
        public IPart getPart(final ForgeDirection facing) {
            return facing == ForgeDirection.UNKNOWN ? this.center : facing == ForgeDirection.WEST ? this.side : null;
        }

        @Override
        public IGridNode getGridNode(final ForgeDirection facing) {
            throw new AssertionError("A resolved part must take precedence over the cable host fallback");
        }
    }

    private static final class MonitorWorld extends TrackingWorld {

        TileEntity tile;
        boolean loaded = true;
        int tileReads;
        int chunkChecks;
        private final IChunkProvider chunks = (IChunkProvider) Proxy.newProxyInstance(
            IChunkProvider.class.getClassLoader(),
            new Class<?>[] { IChunkProvider.class },
            (proxy, method, args) -> {
                if (method.getName()
                    .equals("chunkExists")) {
                    this.chunkChecks++;
                    return this.loaded;
                }
                throw new AssertionError("Monitor attempted chunk work: " + method.getName());
            });

        @Override
        public IChunkProvider getChunkProvider() {
            return this.chunks;
        }

        @Override
        public TileEntity getTileEntity(final int x, final int y, final int z) {
            this.tileReads++;
            return this.tile;
        }
    }

    private static final class MonitorPlayer extends EntityPlayer {

        int messages;

        MonitorPlayer(final World world) {
            super(world, new GameProfile(UUID.fromString("d390b64e-629c-4dba-a2a9-a820292a168a"), "Monitor Test"));
            setPosition(0.5, 0.5, 0.5);
        }

        @Override
        public void addChatMessage(final IChatComponent message) {
            this.messages++;
        }

        @Override
        public boolean canCommandSenderUseCommand(final int level, final String command) {
            return false;
        }

        @Override
        public ChunkCoordinates getPlayerCoordinates() {
            return new ChunkCoordinates(0, 0, 0);
        }
    }

    public void all162HatchesUseNativeNonLaserVoltagePortsAndMeTraces() throws Exception {
        int checked = 0;
        for (final MEEnergyCatalog.Entry entry : MEEnergyCatalog.entries()) {
            final MEEnergySpec spec = entry.spec();
            final IMEEnergyEndpoint host = hatch(
                spec.role(),
                spec.tier(),
                spec.family() == MEEnergySpec.Family.STANDARD ? 0 : spec.amperage());
            final ITexture port = MEEnergyPresentation.port(spec);
            assertNotNull(port);
            assertNotSame(Textures.BlockIcons.OVERLAYS_ENERGY_IN_MULTI_LASER[spec.tier() + 1], port);
            assertNotSame(Textures.BlockIcons.OVERLAYS_ENERGY_OUT_MULTI_LASER[spec.tier() + 1], port);
            for (final String state : new String[] { "getTexturesActive", "getTexturesInactive" }) {
                final ITexture[] layers = (ITexture[]) host.getClass()
                    .getMethod(state, ITexture.class)
                    .invoke(host, new Object[] { null });
                assertEquals(4, layers.length);
                assertSame(port, layers[2]);
                assertNotNull(layers[3]);
            }
            assertEquals(
                spec.amperage() > (spec.role() == Role.ENERGY || spec.tier() < 8 ? 64 : 256),
                MEEnergyPresentation.highPort(spec));
            checked++;
        }
        assertEquals(162, checked);
        assertSame(
            Textures.BlockIcons.OVERLAYS_ENERGY_OUT_MULTI_64A[6],
            MEEnergyPresentation.port(MEEnergySpec.multi(Role.DYNAMO, 5, 256)));
        assertTrue(MEEnergyPresentation.highPort(MEEnergySpec.multi(Role.DYNAMO, 5, 256)));
        assertSame(
            Textures.BlockIcons.OVERLAYS_ENERGY_IN_MULTI_4A[6],
            MEEnergyPresentation.port(MEEnergySpec.multi(Role.ENERGY, 5, 4)));
        assertSame(
            Textures.BlockIcons.OVERLAYS_ENERGY_OUT_MULTI_256A[9],
            MEEnergyPresentation.port(MEEnergySpec.multi(Role.DYNAMO, 8, 256)));
    }

    public void firstPartialTickIsExcludedAndNoRemainingBudgetMeansNoStockRead() throws Exception {
        final Frame frame = new Frame();
        frame.add(hatch(Role.DYNAMO, 5, 4), 0);
        try (MEEnergyMonitor.Watch watch = frame.cache.watch()) {
            final MEEnergyMonitor monitor = watch.monitor();
            final long start = MEEnergyTickClock.now();
            frame.cache.recordMonitorTransfer(0, 200, 190, start);
            assertEquals(0, monitor.sample(start, 0));
            assertEquals(0, monitor.stockReads());
            advance(1);
            frame.cache.recordMonitorTransfer(0, 20, 19, MEEnergyTickClock.now());
            advance(19);
            monitor.advance(MEEnergyTickClock.now());
            assertEquals(-1, monitor.flowEnd());
            advance(1);
            monitor.advance(MEEnergyTickClock.now());
            assertEquals(start + 21, monitor.flowEnd());
            assertEquals(BigInteger.valueOf(20), monitor.flow(0).gross);
        }
    }

    public void observersShareOneSampleBudgetAndClosingStopsTelemetry() throws Exception {
        final Frame frame = new Frame();
        for (int index = 0; index < 100; index++) frame.add(hatch(Role.DYNAMO, 5, 4), 0);
        frame.cache.onUpdateTick();
        assertNull(field(MEEnergyGridCache.class, "monitor").get(frame.cache));
        final MEEnergyMonitor.Watch first = frame.cache.watch(), second = frame.cache.watch();
        final MEEnergyMonitor monitor = first.monitor();
        assertSame(monitor, second.monitor());
        long before = monitor.stockReads();
        frame.cache.onUpdateTick();
        assertEquals(32, monitor.stockReads() - before);
        frame.cache.onUpdateTick();
        assertEquals(32, monitor.stockReads() - before);
        assertTrue(monitor.updating());
        first.close();
        first.close();
        assertTrue(second.touch());
        for (int tick = 0; tick < 3; tick++) {
            advance(1);
            before = monitor.stockReads();
            frame.cache.onUpdateTick();
            assertTrue(monitor.stockReads() - before <= 32);
            assertTrue(frame.cache.maxTickWork() <= 512);
        }
        assertEquals(
            100,
            monitor.row(0)
                .sources());
        assertEquals(
            100,
            monitor.row(0)
                .onlineSources());
        assertFalse(monitor.updating());
        second.close();
        assertFalse(frame.cache.isMonitoring(monitor));
        before = monitor.stockReads();
        advance(40);
        frame.cache.onUpdateTick();
        assertEquals(before, monitor.stockReads());
        final MEEnergyMonitor.Watch reopened = frame.cache.watch();
        assertNotSame(monitor, reopened.monitor());
        assertEquals(
            -1,
            reopened.monitor()
                .flowEnd());
        advance(100);
        frame.cache.onUpdateTick();
        assertFalse(reopened.touch());
        reopened.close();
    }

    public void stockCountsLimitsAndRawOverCapacityAggregateAcrossTiersByColor() throws Exception {
        final Frame frame = new Frame();
        final IMEEnergyEndpoint source = hatch(Role.DYNAMO, 5, 4), offline = hatch(Role.DYNAMO, 7, 16),
            target = hatch(Role.ENERGY, 13, 4), white = hatch(Role.DYNAMO, 13, 16777216);
        frame.add(source, 2);
        final FakeNode offlineNode = frame.add(offline, 2);
        offlineNode.channel = false;
        frame.add(target, 2);
        frame.add(white, 16);
        final IMEEnergyEndpoint secondWhite = hatch(Role.DYNAMO, 12, 4194304);
        frame.add(secondWhite, 16);
        source.machine()
            .setEUVar(
                source.spec()
                    .capacity() + 17);
        offline.machine()
            .setEUVar(-1);
        target.machine()
            .setEUVar(
                target.spec()
                    .capacity());
        white.machine()
            .setEUVar(Long.MAX_VALUE);
        secondWhite.machine()
            .setEUVar(Long.MAX_VALUE);
        frame.cache.onUpdateTick();
        try (MEEnergyMonitor.Watch watch = frame.cache.watch()) {
            frame.cache.onUpdateTick();
            final MEEnergyMonitorRow row = watch.monitor()
                .row(2);
            assertEquals(2, row.sources());
            assertEquals(1, row.onlineSources());
            assertEquals(1, row.targets());
            assertEquals(1, row.invalidStocks());
            assertEquals(
                BigInteger.valueOf(
                    source.spec()
                        .capacity())
                    .add(
                        BigInteger.valueOf(
                            offline.spec()
                                .capacity())),
                row.amount(MEEnergyMonitorRow.SOURCE_CAPACITY));
            assertEquals(
                BigInteger.valueOf(
                    target.spec()
                        .capacity()),
                row.amount(MEEnergyMonitorRow.TARGET_CAPACITY));
            assertEquals(
                BigInteger.valueOf(
                    source.spec()
                        .capacity() + 17),
                row.amount(0));
            assertEquals(
                BigInteger.valueOf(
                    source.spec()
                        .power()
                        + offline.spec()
                            .power()),
                row.amount(4));
            assertEquals(
                BigInteger.valueOf(
                    source.spec()
                        .power()),
                row.amount(5));
            assertEquals(
                BigInteger.valueOf(
                    target.spec()
                        .power()),
                row.amount(6));
            assertEquals(
                BigInteger.valueOf(Long.MAX_VALUE)
                    .multiply(BigInteger.valueOf(2)),
                watch.monitor()
                    .row(16)
                    .amount(0));
            assertEquals(
                0,
                watch.monitor()
                    .row(0)
                    .sources());
        }
    }

    public void actualCommitsAreCountedOnceWithNativeIntegerLossCredit() throws Exception {
        final Frame frame = new Frame();
        final IMEEnergyEndpoint source = hatch(Role.DYNAMO, 5, 4), target = hatch(Role.ENERGY, 13, 4);
        frame.add(source, 2);
        frame.add(target, 2);
        frame.cache.onUpdateTick();
        source.machine()
            .setEUVar(
                source.spec()
                    .capacity());
        advance(24);
        try (MEEnergyMonitor.Watch watch = frame.cache.watch()) {
            advance(1);
            final long before = source.readEU();
            final MEEnergyGridCache.Member from = frame.cache.first(Role.DYNAMO, 2),
                to = frame.cache.first(Role.ENERGY, 2);
            assertEquals(
                19,
                frame.cache.transfers()
                    .commit(frame.cache, frame.cache.epoch(), from, to, 19, MEEnergyTickClock.now()));
            assertEquals(
                1,
                frame.cache.transfers()
                    .commit(frame.cache, frame.cache.epoch(), from, to, 1, MEEnergyTickClock.now()));
            assertEquals(
                0,
                frame.cache.transfers()
                    .commit(frame.cache, frame.cache.epoch(), from, to, 0, MEEnergyTickClock.now()));
            assertEquals(
                -1,
                watch.monitor()
                    .flowEnd());
            advance(20);
            watch.monitor()
                .advance(MEEnergyTickClock.now());
            final MEEnergyMonitorWindow.Value flow = watch.monitor()
                .flow(2);
            assertEquals(BigInteger.valueOf(before - source.readEU()), flow.gross);
            assertEquals(BigInteger.valueOf(target.readEU()), flow.net);
            assertEquals(BigInteger.valueOf(22), flow.gross);
            assertEquals(BigInteger.valueOf(2), flow.loss());
            assertEquals(
                BigInteger.ZERO,
                watch.monitor()
                    .flow(0).gross);
            assertEquals(
                BigInteger.valueOf(22),
                MEEnergyMonitorRow.decode(
                    watch.monitor()
                        .encodedRow(2))
                    .amount(7));
        }
    }

    public void membershipChangesDiscardPartialSamplesAndReleaseRemovedCursor() throws Exception {
        final Frame frame = new Frame();
        final List<FakeNode> nodes = new ArrayList<>();
        for (int index = 0; index < 80; index++) nodes.add(frame.add(hatch(Role.DYNAMO, 5, 4), 0));
        frame.cache.onUpdateTick();
        try (MEEnergyMonitor.Watch watch = frame.cache.watch()) {
            final MEEnergyMonitor monitor = watch.monitor();
            frame.cache.onUpdateTick();
            assertEquals(0, monitor.stockVersion());
            final FakeNode removed = nodes.get(40);
            frame.cache.removeNode(removed.node, removed.host);
            assertNull(field(MEEnergyMonitor.class, "cursor").get(monitor));
            for (int tick = 0; tick < 4; tick++) {
                advance(1);
                frame.cache.onUpdateTick();
            }
            assertEquals(1, monitor.stockVersion());
            assertEquals(
                79,
                monitor.row(0)
                    .sources());
            final FakeNode recolored = nodes.get(0);
            recolored.host.machine()
                .getBaseMetaTileEntity()
                .setColorization((byte) 0);
            recolored.host.energyState()
                .configurationChanged();
            recolored.host.nodeSupport()
                .configurationChanged();
            assertTrue(monitor.updating());
            for (int tick = 0; tick < 4; tick++) {
                advance(1);
                frame.cache.onUpdateTick();
            }
            assertEquals(
                78,
                monitor.row(0)
                    .sources());
            assertEquals(
                1,
                monitor.row(1)
                    .sources());
        }
    }

    public void observationDoesNotChangeEnergyServiceOrFairness() throws Exception {
        final Frame observed = new Frame(), control = new Frame();
        observed.cache = new MEEnergyGridCache(observed.grid, 10, 3);
        control.cache = new MEEnergyGridCache(control.grid, 10, 3);
        final List<IMEEnergyEndpoint> sources = new ArrayList<>(), targets = new ArrayList<>();
        for (final Frame frame : new Frame[] { observed, control }) {
            for (int index = 0; index < 12; index++) {
                final IMEEnergyEndpoint source = hatch(Role.DYNAMO, 5, 16), target = hatch(Role.ENERGY, 5, 4);
                frame.add(source, index % 3);
                frame.add(target, index % 3);
                source.machine()
                    .setEUVar(
                        source.spec()
                            .capacity());
                target.machine()
                    .setEUVar(
                        target.spec()
                            .capacity());
                sources.add(source);
                targets.add(target);
            }
            frame.cache.onUpdateTick();
        }
        try (MEEnergyMonitor.Watch watch = observed.cache.watch()) {
            int misses = 0;
            for (int tick = 0; tick < 600; tick++) {
                advance(1);
                watch.touch();
                for (int index = 0; index < 24; index++) {
                    final IMEEnergyEndpoint source = sources.get(index), target = targets.get(index);
                    source.machine()
                        .setEUVar(
                            source.spec()
                                .capacity());
                    final long draw = target.spec()
                        .power() * 5
                        / 4;
                    if (target.readEU() < draw) misses++;
                    else target.machine()
                        .setEUVar(target.readEU() - draw);
                    target.nodeSupport()
                        .pollDemandWake(MEEnergyTickClock.now());
                }
                observed.cache.onUpdateTick();
                control.cache.onUpdateTick();
                for (int index = 0; index < 12; index++) {
                    assertEquals(
                        sources.get(index)
                            .readEU(),
                        sources.get(index + 12)
                            .readEU());
                    assertEquals(
                        targets.get(index)
                            .readEU(),
                        targets.get(index + 12)
                            .readEU());
                    assertEquals(
                        sources.get(index)
                            .energyState()
                            .lossAccount()
                            .credit(),
                        sources.get(index + 12)
                            .energyState()
                            .lossAccount()
                            .credit());
                }
            }
            assertEquals(0, misses);
            assertEquals(
                control.cache.transfers()
                    .commits(),
                observed.cache.transfers()
                    .commits());
            assertEquals(
                control.cache.transfers()
                    .reads(),
                observed.cache.transfers()
                    .reads());
            assertTrue(observed.cache.maxTickWork() <= 512);
            assertTrue(
                watch.monitor()
                    .stockReads() > 0);
        }
    }
}
