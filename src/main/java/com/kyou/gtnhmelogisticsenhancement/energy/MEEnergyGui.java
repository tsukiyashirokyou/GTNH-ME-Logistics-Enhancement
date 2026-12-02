package com.kyou.gtnhmelogisticsenhancement.energy;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.cleanroommc.modularui.value.sync.LongSyncValue;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.kyou.gtnhmelogisticsenhancement.gui.CompactAmount;
import com.kyou.gtnhmelogisticsenhancement.gui.MachineGuiTheme;

/** Read-only, server-to-client values; sampled only while a viewer has this panel open. */
public final class MEEnergyGui {

    private MEEnergyGui() {}

    public static ModularPanel build(final IMEEnergyEndpoint host, final PanelSyncManager sync,
        final UISettings settings) {
        settings.canInteractWith(host.nodeSupport()::canConfigure);
        final LongSyncValue stored = new LongSyncValue(host::readEU);
        final IntSyncValue network = new IntSyncValue(
            () -> host.isBooting() ? 1 : host.isActive() ? 2 : host.isPowered() ? 3 : 0);
        final IntSyncValue color = new IntSyncValue(host::businessColor);
        final IntSyncValue faces = new IntSyncValue(() -> host.connectsToAllSides() ? 1 : 0);
        final IntSyncValue fault = new IntSyncValue(
            () -> host.energyState()
                .diagnostic()
                .isEmpty()
                && host.nodeSupport()
                    .diagnostic()
                    .isEmpty() ? 0 : 1);
        sync.syncValue("eu", stored);
        sync.syncValue("network", network);
        sync.syncValue("color", color);
        sync.syncValue("faces", faces);
        sync.syncValue("fault", fault);
        final MEEnergySpec spec = host.spec();
        final ModularPanel panel = MachineGuiTheme.panel(
            "meEU",
            232,
            113,
            IKey.lang(
                "gtnhmelogisticsenhancement.energy."
                    + (spec.role() == MEEnergySpec.Role.ENERGY ? "energy_name" : "dynamo_name")));
        panel.child(MachineGuiTheme.surface(8, 26, 216, 38, MachineGuiTheme.SURFACE));
        panel.child(
            MachineGuiTheme
                .label(
                    IKey.str(
                        MEEnergyPresentation
                            .text("spec", spec.tierName(), CompactAmount.format(spec.voltage()), spec.amperage())),
                    MachineGuiTheme.MUTED)
                .pos(13, 34));
        final String capacity = CompactAmount.format(spec.capacity());
        panel.child(
            MachineGuiTheme
                .label(
                    IKey.dynamic(
                        () -> MEEnergyPresentation
                            .text("stock", CompactAmount.format(stored.getLongValue()), capacity)),
                    MachineGuiTheme.TEXT)
                .pos(13, 49)
                .tooltipDynamic(tooltip -> {
                    tooltip.addLine(MEEnergyPresentation.text("stock", stored.getLongValue(), spec.capacity()));
                    tooltip.addLine(MEEnergyPresentation.text("offline_note"));
                    tooltip.addLine(MEEnergyPresentation.text("removal_note"));
                }));
        panel.child(MachineGuiTheme.surface(8, 68, 216, 37, MachineGuiTheme.INSET));
        panel
            .child(
                MachineGuiTheme
                    .label(
                        IKey.dynamic(
                            () -> MEEnergyPresentation
                                .text("color", MEEnergyPresentation.colorName(color.getIntValue()))),
                        MachineGuiTheme.TEXT)
                    .pos(13, 74)
                    .addTooltipLine(MEEnergyPresentation.text("paint_note")));
        panel.child(
            MachineGuiTheme
                .label(
                    IKey.dynamic(() -> MEEnergyPresentation.text("faces." + faces.getIntValue())),
                    MachineGuiTheme.MUTED)
                .pos(13, 90)
                .addTooltipLine(MEEnergyPresentation.text("faces_note")));
        panel.child(
            MachineGuiTheme
                .label(
                    IKey.dynamic(
                        () -> fault.getIntValue() == 0 ? MEEnergyPresentation.text("network." + network.getIntValue())
                            : MEEnergyPresentation.text("fault")),
                    MachineGuiTheme.MUTED)
                .color(() -> fault.getIntValue() == 0 ? MachineGuiTheme.MUTED : MachineGuiTheme.WARNING)
                .alignment(Alignment.CenterRight)
                .size(86, 11)
                .scale(0.8f)
                .pos(133, 32)
                .addTooltipLine(MEEnergyPresentation.text("loss_note")));
        return panel;
    }
}
