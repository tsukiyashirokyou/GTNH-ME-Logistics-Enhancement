package com.kyou.gtnhmelogisticsenhancement.gui;

import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.Rectangle;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.TextWidget;

/** The addon machine panels share a light chassis, blue header, and inset slot grid. */
public final class MachineGuiTheme {

    public static final int FRAME = 0xFF537B9B;
    public static final int PANEL = 0xFFE9F3FC;
    public static final int HEADER = 0xFF194D76;
    public static final int ACCENT = 0xFF4CBCE4;
    public static final int SURFACE = 0xFFF7FBFF;
    public static final int INSET = 0xFFD5E7F5;
    public static final int CONTROL = 0xFFBFD9EC;
    public static final int HOVER = 0xFF9DD8F2;
    public static final int TEXT = 0xFF173653;
    public static final int MUTED = 0xFF456582;
    public static final int WHITE = 0xFFF7FCFF;
    public static final int WARNING = 0xFF9B491E;

    public static final IDrawable BUTTON = fill(CONTROL);
    public static final IDrawable HOVER_BUTTON = fill(HOVER);
    public static final IDrawable SELECTED_BUTTON = fill(HEADER);
    public static final IDrawable SLOT = IDrawable.of(
        fill(INSET),
        new Rectangle().color(FRAME)
            .hollow(1));

    private MachineGuiTheme() {}

    public static ModularPanel panel(final String name, final int width, final int height, final IKey title) {
        final ModularPanel panel = ModularPanel.defaultPanel(name, width, height)
            .background(
                fill(PANEL),
                new Rectangle().color(FRAME)
                    .hollow(1));
        panel.child(surface(1, 1, width - 2, 19, HEADER));
        panel.child(surface(1, 20, width - 2, 1, ACCENT));
        panel.child(
            label(title, WHITE).pos(8, 7)
                .maxWidth(width - 16));
        return panel;
    }

    public static Widget<?> surface(final int x, final int y, final int width, final int height, final int color) {
        return new Widget<>().pos(x, y)
            .size(width, height)
            .background(fill(color));
    }

    public static TextWidget<?> label(final IKey text, final int color) {
        return text.asWidget()
            .color(color)
            .shadow(false);
    }

    public static ButtonWidget<?> button() {
        return new ButtonWidget<>().background(BUTTON)
            .hoverBackground(HOVER_BUTTON);
    }

    private static IDrawable fill(final int color) {
        return new Rectangle().color(color)
            .canApplyTheme(false);
    }
}
