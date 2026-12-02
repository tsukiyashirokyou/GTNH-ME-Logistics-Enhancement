package com.kyou.gtnhmelogisticsenhancement.energy;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.value.IIntValue;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.kyou.gtnhmelogisticsenhancement.gui.MachineGuiTheme;

import gregtech.api.enums.ItemList;
import gregtech.api.modularui2.GTGuis;
import gregtech.common.modularui2.factory.SelectItemGuiBuilder;

/** The native infinite-spray-can palette, selecting a monitor filter without changing any hatch paint. */
final class MEEnergyMonitorColorSelector {

    private static final String PREFIX = "gtnhmelogisticsenhancement.monitor.";

    private MEEnergyMonitorColorSelector() {}

    static ButtonWidget<?> button(final ModularPanel parent, final IIntValue<?> color) {
        // The palette has no synced widgets. Only the existing, guarded main-panel filter is changed.
        final IPanelHandler picker = IPanelHandler.simple(parent, (panel, player) -> popup(color), true);
        return MachineGuiTheme.button()
            .name("meEnergyColorSelector")
            .overlay(
                IKey.dynamic(() -> StatCollector.translateToLocal(PREFIX + "color." + color.getIntValue()) + "  +")
                    .color(MachineGuiTheme.TEXT)
                    .shadow(false))
            .tooltipBuilder(tooltip -> tooltip.add(StatCollector.translateToLocal(PREFIX + "select_color")))
            .onMousePressed(mouseButton -> {
                if (mouseButton != 0) return false;
                // Reopening starts from the server-confirmed filter, including a rejected stale selection.
                picker.deleteCachedPanel();
                picker.openPanel();
                return true;
            });
    }

    static ModularPanel popup(final IIntValue<?> color) {
        final ModularPanel popup = GTGuis.createPopUpPanel("meEnergyColorPalette", true, true);
        // Match the native spray-can display list without loading its unrelated item behaviors.
        final List<ItemStack> choices = new ArrayList<>(MEEnergyGroupPlanner.COLOR_COUNT);
        for (int dye = 0; dye < 16; dye++) choices.add(new ItemStack(Items.dye, 1, dye));
        choices.add(ItemList.Spray_Color_Remover.get(1));
        final SelectItemGuiBuilder selector = new SelectItemGuiBuilder(popup, choices)
            .setTitle(IKey.lang(PREFIX + "select_color"))
            .setSelected(toChoice(color.getIntValue()))
            .setCurrentItemWidgetCustomizer(
                widget -> widget.tooltipBuilder(
                    tooltip -> tooltip.clearText()
                        .add(StatCollector.translateToLocal(PREFIX + "color." + color.getIntValue()))));
        selector.setChoiceWidgetCustomizer((choice, widget) -> {
            final int group = toColor(choice);
            widget.name("meEnergyColor" + group)
                .tooltipBuilder(
                    tooltip -> tooltip.clearText()
                        .add(StatCollector.translateToLocal(PREFIX + "color." + group)))
                .onMousePressed(mouseButton -> {
                    if (mouseButton != 0) return false;
                    selector.setSelected(choice);
                    color.setIntValue(group);
                    popup.closeIfOpen();
                    return true;
                });
        });
        return selector.build();
    }

    /** Native palette: dye metadata 0..15, followed by the solvent/unpainted choice at 16. */
    static int toChoice(final int color) {
        checkColor(color);
        return color == 0 ? 16 : color - 1;
    }

    static int toColor(final int choice) {
        checkColor(choice);
        return choice == 16 ? 0 : choice + 1;
    }

    private static void checkColor(final int color) {
        if (color < 0 || color >= MEEnergyGroupPlanner.COLOR_COUNT)
            throw new IllegalArgumentException("Invalid monitor color");
    }
}
