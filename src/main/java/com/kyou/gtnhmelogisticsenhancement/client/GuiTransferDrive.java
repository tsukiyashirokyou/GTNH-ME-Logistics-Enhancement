package com.kyou.gtnhmelogisticsenhancement.client;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.StatCollector;

import org.lwjgl.input.Keyboard;

import com.kyou.gtnhmelogisticsenhancement.gui.ConfigurationInput;
import com.kyou.gtnhmelogisticsenhancement.gui.ContainerTransferDrive;
import com.kyou.gtnhmelogisticsenhancement.gui.DriveGuiAction;
import com.kyou.gtnhmelogisticsenhancement.gui.DriveGuiNetwork;
import com.kyou.gtnhmelogisticsenhancement.gui.MachineGuiTheme;
import com.kyou.gtnhmelogisticsenhancement.tile.DriveSlotLayout;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** A compact, texture-independent machine panel. Configuration always comes from the server snapshot. */
@SideOnly(Side.CLIENT)
public final class GuiTransferDrive extends GuiContainer {

    private static final int CHECK_CYCLES_BUTTON = 24;
    private static final String FAILURE_MARKER = " " + EnumChatFormatting.RED + "!";

    private final ContainerTransferDrive container;
    private GuiTextField period;
    private GuiTextField name;
    private GuiTextField priority;
    private GuiTextField storagePriority;
    private GuiTextField fillPercent;
    private int fillGroup;
    private long fillRevision;
    private String selectedId = "";
    private int targetPage;
    private long editorRevision;
    private int periodGroup;
    private long periodRevision;
    private int storagePriorityGroup;
    private long storagePriorityRevision;
    private String localError = "";
    private boolean metadataSubmitted;
    private long clickSequence;

    public GuiTransferDrive(final ContainerTransferDrive container) {
        super(container);
        this.container = container;
        this.xSize = 318;
        this.ySize = 236;
    }

    private static String tr(final String key, final Object... arguments) {
        return StatCollector.translateToLocalFormatted("gtnhmelogisticsenhancement.gui." + key, arguments);
    }

    private static String translatedOr(final String key, final String fallback) {
        return StatCollector.canTranslate("gtnhmelogisticsenhancement.gui." + key) ? tr(key) : tr(fallback);
    }

    private static String targetName(final NBTTagCompound target) {
        final String name = target.getString("name");
        return "ME Dual Interface".equals(name) ? tr("default_target_name") : name;
    }

    private static String failureText(final String reason) {
        return tr("last_transfer_failure", translatedOr("transfer_failure." + reason, "transfer_failure.unknown"));
    }

    private String feedbackText() {
        if (!this.localError.isEmpty()) return this.localError;
        return translatedOr(
            this.state()
                .getString("feedback"),
            "waiting_for_server");
    }

    private String editedName() {
        final NBTTagCompound target = this.selected();
        final String edited = this.name.getText();
        // A translated default label is presentation only; saving a priority must preserve the stored alias.
        return target != null && edited.equals(targetName(target)) ? target.getString("name") : edited;
    }

    @Override
    public void initGui() {
        super.initGui();
        Keyboard.enableRepeatEvents(true);
        this.buttonList.clear();
        for (int group = 0; group < DriveSlotLayout.GROUP_COUNT; group++) {
            this.button(group, 10 + group * 20, 23, 19, Integer.toString(group + 1));
        }
        this.button(10, 9, 104, 51, tr("unassigned"));
        this.button(11, 62, 104, 51, tr("automatic"));
        this.button(12, 115, 104, 51, tr("specific"));
        this.button(13, 9, 124, 157, "");
        this.button(14, 133, 142, 33, tr("apply"));
        this.button(15, 183, 91, 28, "<");
        this.button(16, 284, 91, 28, ">");
        this.button(17, 257, 167, 55, tr("save"));
        this.button(18, 183, 187, 129, tr("delete"));
        this.button(19, 137, 64, 29, tr("set"));
        this.button(CHECK_CYCLES_BUTTON, 242, 3, 70, tr("check_cycles"));
        this.buttonList.add(new DriveButton(9, 142, 79, 24, 14, tr("set")));
        for (int row = 0; row < 4; row++) {
            this.button(20 + row, 203, 23 + row * 17, 109, "");
            this.button(30 + row, 183, 23 + row * 17, 18, "");
        }
        this.period = this.field(70, 143, 60, ConfigurationInput.MAX_NUMBER_LENGTH);
        this.name = this.field(183, 135, 129, ConfigurationInput.MAX_TEXT_BYTES);
        this.priority = this.field(183, 168, 69, ConfigurationInput.MAX_NUMBER_LENGTH);
        this.storagePriority = this.field(60, 65, 76, ConfigurationInput.MAX_NUMBER_LENGTH);
        this.fillPercent = this.field(108, 80, 31, ConfigurationInput.MAX_NUMBER_LENGTH);
        this.refreshFillEditor();
        this.refreshPeriodEditor();
        this.refreshStoragePriorityEditor();
        this.select(this.selectedId);
    }

    private void button(final int id, final int x, final int y, final int width, final String label) {
        this.buttonList.add(new DriveButton(id, x, y, width, 16, label));
    }

    private GuiTextField field(final int x, final int y, final int width, final int length) {
        final GuiTextField field = new GuiTextField(this.fontRendererObj, this.guiLeft + x, this.guiTop + y, width, 14);
        field.setMaxStringLength(length);
        field.setEnableBackgroundDrawing(false);
        field.setTextColor(MachineGuiTheme.TEXT);
        field.setDisabledTextColour(MachineGuiTheme.MUTED);
        return field;
    }

    private NBTTagCompound state() {
        return this.container.getClientState();
    }

    private void refreshFillEditor() {
        this.fillGroup = this.state()
            .getInteger("page");
        final String key = "fill" + this.fillGroup;
        this.fillPercent.setText(
            Integer.toString(
                this.state()
                    .hasKey(key)
                        ? this.state()
                            .getInteger(key)
                        : 100));
        this.fillRevision = this.state()
            .getLong("revision");
    }

    private void refreshPeriodEditor() {
        this.periodGroup = this.state()
            .getInteger("page");
        this.period.setText(
            Integer.toString(
                this.state()
                    .getInteger("period" + this.periodGroup)));
        this.periodRevision = this.state()
            .getLong("revision");
    }

    private void refreshStoragePriorityEditor() {
        this.storagePriorityGroup = this.state()
            .getInteger("page");
        this.storagePriority.setText(
            Integer.toString(
                this.state()
                    .getInteger("storagePriority" + this.storagePriorityGroup)));
        this.storagePriorityRevision = this.state()
            .getLong("revision");
    }

    private NBTTagList targets() {
        return this.state()
            .getTagList("targets", 10);
    }

    private NBTTagList chosen() {
        return this.state()
            .getTagList(
                "selected" + this.state()
                    .getInteger("page"),
                8);
    }

    private boolean isChosen(final String id) {
        final NBTTagList selected = this.chosen();
        for (int index = 0; index < selected.tagCount(); index++) {
            if (id.equals(selected.getStringTagAt(index))) {
                return true;
            }
        }
        return false;
    }

    private NBTTagCompound selected() {
        final NBTTagList targets = this.targets();
        for (int index = 0; index < targets.tagCount(); index++) {
            final NBTTagCompound target = targets.getCompoundTagAt(index);
            if (target.getString("id")
                .equals(this.selectedId)) {
                return target;
            }
        }
        return null;
    }

    private void select(final String id) {
        this.selectedId = id;
        final NBTTagCompound target = this.selected();
        this.name.setText(target == null ? "" : targetName(target));
        this.priority.setText(target == null ? "" : Integer.toString(target.getInteger("priority")));
        this.name.setVisible(target != null);
        this.priority.setVisible(target != null);
        this.name.setFocused(false);
        this.priority.setFocused(false);
        this.editorRevision = this.state()
            .getLong("revision");
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        this.period.updateCursorCounter();
        this.name.updateCursorCounter();
        this.priority.updateCursorCounter();
        this.storagePriority.updateCursorCounter();
        this.fillPercent.updateCursorCounter();
        if (this.fillGroup != this.state()
            .getInteger("page")) {
            this.fillPercent.setFocused(false);
            this.refreshFillEditor();
        } else if (!this.fillPercent.isFocused()) {
            this.refreshFillEditor();
        }
        if (this.metadataSubmitted && this.state()
            .getLong("revision") != this.editorRevision) {
            this.metadataSubmitted = false;
            this.select(this.selectedId);
        }
        if (this.periodGroup != this.state()
            .getInteger("page")) {
            this.period.setFocused(false);
            this.refreshPeriodEditor();
        } else if (!this.period.isFocused()) {
            this.refreshPeriodEditor();
        }
        if (this.storagePriorityGroup != this.state()
            .getInteger("page")) {
            this.storagePriority.setFocused(false);
            this.refreshStoragePriorityEditor();
        } else if (!this.storagePriority.isFocused()) {
            this.refreshStoragePriorityEditor();
        }
        if (!this.selectedId.isEmpty() && this.selected() == null) {
            this.select("");
        }
        this.targetPage = Math.min(
            this.targetPage,
            Math.max(
                0,
                (this.targets()
                    .tagCount() - 1) / 4));
        final boolean editable = this.state()
            .hasKey("session")
            && !this.state()
                .getBoolean("locked");
        for (final Object element : this.buttonList) {
            final GuiButton button = (GuiButton) element;
            button.enabled = editable;
            if (button.id < DriveSlotLayout.GROUP_COUNT) {
                final String failure = this.state()
                    .getString("groupFailure" + button.id);
                button.displayString = Integer.toString(button.id + 1) + (failure.isEmpty() ? "" : FAILURE_MARKER);
                button.enabled = this.state()
                    .hasKey("session")
                    && button.id != this.state()
                        .getInteger("page");
            } else if (button.id == 17 || button.id == 18) {
                button.visible = this.selected() != null;
                button.enabled &= button.visible;
            } else if (button.id == 13) {
                button.displayString = tr(
                    "access",
                    translatedOr(
                        "access_mode." + this.state()
                            .getString("access"),
                        "access_mode.UNKNOWN"));
            } else if (button.id == 15 || button.id == 16) {
                button.enabled = button.id == 15 ? this.targetPage > 0
                    : (this.targetPage + 1) * 4 < this.targets()
                        .tagCount();
            } else if (button.id == CHECK_CYCLES_BUTTON) {
                button.enabled &= this.targets()
                    .tagCount() > 0;
            } else if (button.id >= 20) {
                final boolean checkbox = button.id >= 30;
                final int index = this.targetPage * 4 + button.id - (checkbox ? 30 : 20);
                button.visible = index < this.targets()
                    .tagCount();
                button.enabled = button.visible && (!checkbox || editable);
                if (button.visible) {
                    final NBTTagCompound target = this.targets()
                        .getCompoundTagAt(index);
                    final String failureMarker = target.getString("failure")
                        .isEmpty() ? "" : FAILURE_MARKER;
                    button.displayString = checkbox ? (this.isChosen(target.getString("id")) ? "x" : "-")
                        : this.fontRendererObj.trimStringToWidth(
                            (target.getBoolean("cycleDetected") ? "! " : "") + (target.getString("id")
                                .equals(this.selectedId) ? "> " : "") + targetName(target),
                            101 - this.fontRendererObj.getStringWidth(failureMarker)) + failureMarker;
                }
            }
        }
    }

    @Override
    protected void actionPerformed(final GuiButton button) {
        this.localError = "";
        final int group = this.state()
            .getInteger("page");
        if (button.id < DriveSlotLayout.GROUP_COUNT) {
            this.request(
                DriveGuiAction.Kind.PAGE,
                button.id,
                "",
                "",
                this.state()
                    .getLong("revision"));
        } else if (button.id == CHECK_CYCLES_BUTTON) {
            this.request(
                DriveGuiAction.Kind.CHECK_CYCLES,
                group,
                "",
                "",
                this.state()
                    .getLong("revision"),
                "");
        } else if (button.id >= 20) {
            final boolean checkbox = button.id >= 30;
            final int index = this.targetPage * 4 + button.id - (checkbox ? 30 : 20);
            if (index < this.targets()
                .tagCount()) {
                final String id = this.targets()
                    .getCompoundTagAt(index)
                    .getString("id");
                if (checkbox) {
                    this.request(
                        DriveGuiAction.Kind.TOGGLE_TARGET,
                        group,
                        "",
                        "",
                        this.state()
                            .getLong("revision"),
                        id);
                } else {
                    this.select(id);
                }
            }
        } else {
            switch (button.id) {
                case 9:
                    if (this.fillGroup != group) {
                        this.fillPercent.setFocused(false);
                        this.refreshFillEditor();
                        break;
                    }
                    this.request(
                        DriveGuiAction.Kind.FILL_PERCENT,
                        this.fillGroup,
                        "",
                        this.fillPercent.getText(),
                        this.fillRevision);
                    this.fillPercent.setFocused(false);
                    break;
                case 10:
                case 11:
                case 12:
                    final DriveGuiAction.Kind kind = button.id == 10 ? DriveGuiAction.Kind.UNASSIGNED
                        : button.id == 11 ? DriveGuiAction.Kind.AUTOMATIC : DriveGuiAction.Kind.SPECIFIC_MODE;
                    this.request(
                        kind,
                        group,
                        "",
                        "",
                        this.state()
                            .getLong("revision"));
                    break;
                case 13:
                    final String current = this.state()
                        .getString("access");
                    final String next = "READ_WRITE".equals(current) ? "READ"
                        : "READ".equals(current) ? "WRITE" : "READ_WRITE";
                    this.request(
                        DriveGuiAction.Kind.ACCESS,
                        group,
                        next,
                        "",
                        this.state()
                            .getLong("revision"));
                    break;
                case 14:
                    if (this.periodGroup != group) {
                        this.period.setFocused(false);
                        this.refreshPeriodEditor();
                        break;
                    }
                    this.request(
                        DriveGuiAction.Kind.PERIOD,
                        this.periodGroup,
                        "",
                        this.period.getText(),
                        this.periodRevision);
                    this.period.setFocused(false);
                    break;
                case 15:
                    this.targetPage--;
                    break;
                case 16:
                    this.targetPage++;
                    break;
                case 17:
                    this.metadataSubmitted = true;
                    this.request(
                        DriveGuiAction.Kind.UPDATE_TARGET,
                        group,
                        this.editedName(),
                        this.priority.getText(),
                        this.editorRevision);
                    break;
                case 18:
                    this.request(
                        DriveGuiAction.Kind.DELETE_TARGET,
                        group,
                        "",
                        "",
                        this.state()
                            .getLong("revision"));
                    break;
                case 19:
                    if (this.storagePriorityGroup != group) {
                        this.storagePriority.setFocused(false);
                        this.refreshStoragePriorityEditor();
                        break;
                    }
                    this.request(
                        DriveGuiAction.Kind.STORAGE_PRIORITY,
                        this.storagePriorityGroup,
                        "",
                        this.storagePriority.getText(),
                        this.storagePriorityRevision);
                    this.storagePriority.setFocused(false);
                    break;
                default:
                    break;
            }
        }
    }

    private void request(final DriveGuiAction.Kind kind, final int group, final String text, final String number,
        final long revision) {
        this.request(kind, group, text, number, revision, this.selectedId);
    }

    private void request(final DriveGuiAction.Kind kind, final int group, final String text, final String number,
        final long revision, final String targetId) {
        if (!this.state()
            .hasKey("session")) {
            return;
        }
        try {
            final UUID id = targetId.isEmpty() ? null : UUID.fromString(targetId);
            final String normalizedText = kind == DriveGuiAction.Kind.UPDATE_TARGET ? ConfigurationInput.alias(text)
                : text;
            final String normalizedNumber = kind
                == DriveGuiAction.Kind.FILL_PERCENT
                    ? Integer.toString(ConfigurationInput.clampInteger(number, 0, 100))
                    : kind
                        == DriveGuiAction.Kind.PERIOD
                            ? Integer.toString(ConfigurationInput.clampInteger(number, 1, 86400))
                            : kind == DriveGuiAction.Kind.UPDATE_TARGET || kind == DriveGuiAction.Kind.STORAGE_PRIORITY
                                ? Integer.toString(
                                    ConfigurationInput.clampInteger(number, Integer.MIN_VALUE, Integer.MAX_VALUE))
                                : number;
            DriveGuiNetwork.request(
                this.container.windowId,
                new DriveGuiAction(
                    kind,
                    UUID.fromString(
                        this.state()
                            .getString("session")),
                    revision,
                    group,
                    id,
                    normalizedText,
                    normalizedNumber));
        } catch (IllegalArgumentException failure) {
            this.localError = tr("invalid");
        }
    }

    @Override
    protected void handleMouseClick(final Slot slot, final int slotId, final int button, final int mode) {
        if (!this.state()
            .hasKey("session")) {
            return;
        }
        final DriveGuiNetwork.ClickMessage message = new DriveGuiNetwork.ClickMessage();
        message.window = this.container.windowId;
        message.session = UUID.fromString(
            this.state()
                .getString("session"));
        message.pageRevision = this.state()
            .getLong("pageRevision");
        message.configurationRevision = this.state()
            .getLong("revision");
        message.sequence = ++this.clickSequence;
        message.slot = slotId;
        message.button = button;
        message.mode = mode;
        DriveGuiNetwork.click(message);
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(final float partialTicks, final int mouseX, final int mouseY) {
        this.surface(0, 0, this.xSize, this.ySize, MachineGuiTheme.FRAME);
        this.surface(1, 1, this.xSize - 1, this.ySize - 1, MachineGuiTheme.PANEL);
        this.surface(1, 1, this.xSize - 1, 20, MachineGuiTheme.HEADER);
        this.surface(1, 20, this.xSize - 1, 21, MachineGuiTheme.ACCENT);
        this.surface(6, 41, 172, 102, MachineGuiTheme.SURFACE);
        this.surface(6, 102, 172, 160, MachineGuiTheme.INSET);
        this.surface(179, 22, 314, 109, MachineGuiTheme.SURFACE);
        this.surface(179, 111, 314, 205, MachineGuiTheme.SURFACE);
        this.surface(179, 207, 314, 232, MachineGuiTheme.INSET);
        for (final Object element : this.container.inventorySlots) {
            final net.minecraft.inventory.Slot slot = (net.minecraft.inventory.Slot) element;
            if (slot.xDisplayPosition >= 0) {
                final int x = this.guiLeft + slot.xDisplayPosition;
                final int y = this.guiTop + slot.yDisplayPosition;
                drawRect(x - 1, y - 1, x + 17, y + 17, MachineGuiTheme.FRAME);
                drawRect(x, y, x + 16, y + 16, MachineGuiTheme.INSET);
            }
        }
    }

    private void surface(final int left, final int top, final int right, final int bottom, final int color) {
        drawRect(this.guiLeft + left, this.guiTop + top, this.guiLeft + right, this.guiTop + bottom, color);
    }

    @Override
    protected void drawGuiContainerForegroundLayer(final int mouseX, final int mouseY) {
        this.line(tr("title"), 9, 7, 165, MachineGuiTheme.WHITE);
        this.line(
            tr(
                "targets",
                this.targets()
                    .tagCount()),
            183,
            7,
            57,
            MachineGuiTheme.WHITE);
        final int group = this.state()
            .getInteger("page");
        this.line(tr("storage_priority_short"), 9, 68, 47);
        this.line(
            tr(
                "route",
                group + 1,
                translatedOr(
                    this.state()
                        .getString("route" + group)
                        .toLowerCase(java.util.Locale.ROOT),
                    "transfer_disabled")),
            9,
            81,
            62);
        this.line(tr("fill_short"), 74, 83, 32);
        final int chosen = this.chosen()
            .tagCount();
        final String mode = this.state()
            .getString("route" + group);
        this.line(
            "AUTOMATIC".equals(mode) ? tr(
                "automatic_targets",
                this.targets()
                    .tagCount())
                : "SPECIFIC".equals(mode) ? tr(chosen == 0 ? "no_selected_targets" : "selected_count", chosen)
                    : tr("transfer_disabled"),
            9,
            93,
            162);
        this.line(tr("period_short"), 9, 146, 58);
        this.line(
            (this.targetPage + 1) + " / "
                + Math.max(
                    1,
                    (this.targets()
                        .tagCount() + 3) / 4),
            224,
            95,
            56);
        if (this.selected() != null) {
            this.line(tr("name"), 183, 125, 129);
            this.line(tr("priority"), 183, 157, 129);
        } else if (this.targets()
            .tagCount() > 0) {
                this.line(tr("select_target"), 183, 121, 129);
            } else {
                this.line(tr("empty_targets"), 183, 49, 129);
            }
        this.line(
            tr(
                "source",
                tr(
                    this.state()
                        .getBoolean("connected") ? "active" : "offline")),
            183,
            210,
            129);
        this.line(this.statusLine(), 183, 221, 129);
    }

    private String statusLine() {
        if (this.state().getBoolean("recovery")) return tr("recovery");
        if (this.state().getBoolean("locked")) return tr("locked");
        final String feedback = this.feedbackText();
        return feedback.equals(tr("ok")) ? this.schedulerStatus() : feedback;
    }

    private void line(final String text, final int x, final int y, final int width) {
        this.line(text, x, y, width, MachineGuiTheme.TEXT);
    }

    private void line(final String text, final int x, final int y, final int width, final int color) {
        this.fontRendererObj.drawString(this.fontRendererObj.trimStringToWidth(text, width), x, y, color);
    }

    private void drawField(final GuiTextField field) {
        if (!field.getVisible()) return;
        final int x = field.xPosition;
        final int y = field.yPosition;
        drawRect(
            x - 3,
            y - 1,
            x + field.width,
            y + field.height,
            field.isFocused() ? MachineGuiTheme.HEADER : MachineGuiTheme.FRAME);
        drawRect(x - 2, y, x + field.width - 1, y + field.height - 1, MachineGuiTheme.SURFACE);
        // With the vanilla background disabled, GuiTextField uses its top-left position as the text origin.
        field.yPosition += 3;
        field.drawTextBox();
        field.yPosition -= 3;
    }

    @Override
    public void drawScreen(final int mouseX, final int mouseY, final float partialTicks) {
        super.drawScreen(mouseX, mouseY, partialTicks);
        this.drawField(this.period);
        this.drawField(this.name);
        this.drawField(this.priority);
        this.drawField(this.storagePriority);
        this.drawField(this.fillPercent);
        if (mouseY >= this.guiTop + 23 && mouseY < this.guiTop + 39) {
            for (int group = 0; group < DriveSlotLayout.GROUP_COUNT; group++) {
                final int tabX = this.guiLeft + 10 + group * 20;
                if (mouseX >= tabX && mouseX < tabX + 19) {
                    final String failure = this.state()
                        .getString("groupFailure" + group);
                    if (!failure.isEmpty()) {
                        this.drawHoveringText(
                            this.fontRendererObj.listFormattedStringToWidth(failureText(failure), 240),
                            mouseX,
                            mouseY,
                            this.fontRendererObj);
                    }
                    break;
                }
            }
        }
        if (mouseX >= this.guiLeft + 9 && mouseX < this.guiLeft + 167
            && mouseY >= this.guiTop + 124
            && mouseY < this.guiTop + 140) {
            this.drawHoveringText(
                this.fontRendererObj.listFormattedStringToWidth(tr("access_hint"), 240),
                mouseX,
                mouseY,
                this.fontRendererObj);
        }
        if (mouseX >= this.guiLeft + 74 && mouseX < this.guiLeft + 167
            && mouseY >= this.guiTop + 79
            && mouseY < this.guiTop + 94) {
            final java.util.List<String> lines = new java.util.ArrayList<>();
            for (final String key : new String[] { "fill_percent", "fill_hint", "fill_bound_hint" }) {
                lines.addAll(this.fontRendererObj.listFormattedStringToWidth(tr(key), 240));
            }
            this.drawHoveringText(lines, mouseX, mouseY, this.fontRendererObj);
        }
        if (mouseX >= this.guiLeft + 9 && mouseX < this.guiLeft + 57
            && mouseY >= this.guiTop + 64
            && mouseY < this.guiTop + 81) {
            final java.util.List<String> lines = new java.util.ArrayList<>();
            lines.addAll(
                this.fontRendererObj.listFormattedStringToWidth(
                    tr(
                        "storage_priority",
                        this.state()
                            .getInteger("page") + 1),
                    240));
            lines.addAll(this.fontRendererObj.listFormattedStringToWidth(tr("storage_priority_hint"), 240));
            this.drawHoveringText(lines, mouseX, mouseY, this.fontRendererObj);
        }
        if (mouseX >= this.guiLeft + 9 && mouseX < this.guiLeft + 167
            && mouseY >= this.guiTop + 142
            && mouseY < this.guiTop + 159) {
            final java.util.List<String> lines = new java.util.ArrayList<>();
            lines.add(
                tr(
                    "period",
                    this.state()
                        .getInteger("page") + 1));
            lines.addAll(this.fontRendererObj.listFormattedStringToWidth(tr("period_hint"), 240));
            this.drawHoveringText(lines, mouseX, mouseY, this.fontRendererObj);
        }
        if (mouseX >= this.guiLeft + 9 && mouseX < this.guiLeft + 172
            && mouseY >= this.guiTop + 81
            && mouseY < this.guiTop + 104
            && (mouseY >= this.guiTop + 94 || mouseX < this.guiLeft + 74)) {
            final java.util.List<String> lines = new java.util.ArrayList<>();
            lines.add(
                tr(
                    "route",
                    this.state()
                        .getInteger("page") + 1,
                    translatedOr(
                        this.state()
                            .getString(
                                "route" + this.state()
                                    .getInteger("page"))
                            .toLowerCase(java.util.Locale.ROOT),
                        "transfer_disabled")));
            lines.add(
                tr(
                    "selected_count",
                    this.chosen()
                        .tagCount()));
            lines.add(tr("select_hint"));
            for (int index = 0; index < this.targets()
                .tagCount(); index++) {
                final NBTTagCompound target = this.targets()
                    .getCompoundTagAt(index);
                if (this.isChosen(target.getString("id"))) {
                    lines.add(targetName(target) + " [" + target.getInteger("priority") + "]");
                }
            }
            // The full selection remains visible through the four-row target pages.
            if (lines.size() > 10) {
                lines.subList(10, lines.size())
                    .clear();
                lines.add(tr("selection_pages"));
            }
            this.drawHoveringText(lines, mouseX, mouseY, this.fontRendererObj);
        }
        if (mouseX >= this.guiLeft + 180 && mouseY >= this.guiTop + 23
            && mouseX < this.guiLeft + this.xSize
            && mouseY < this.guiTop + this.ySize) {
            final java.util.List<String> lines = new java.util.ArrayList<>();
            NBTTagCompound detail = this.selected();
            if (mouseY < this.guiTop + 91) {
                final int index = this.targetPage * 4 + (mouseY - this.guiTop - 23) / 17;
                detail = index < this.targets()
                    .tagCount() ? this.targets()
                        .getCompoundTagAt(index) : null;
            }
            if (detail != null) {
                lines.add(targetName(detail));
                lines.add(
                    tr(
                        "location",
                        detail.getInteger("dimension"),
                        detail.getInteger("x"),
                        detail.getInteger("y"),
                        detail.getInteger("z")));
                lines.add(tr("priority") + ": " + detail.getInteger("priority"));
                lines.add(
                    tr(
                        "last_check",
                        translatedOr("target_status." + detail.getString("status"), "target_status.UNKNOWN")));
                if (detail.getBoolean("cycleDetected")) {
                    lines.add(tr("last_cycle_found"));
                }
                final String failure = detail.getString("failure");
                if (!failure.isEmpty()) {
                    lines.add(failureText(failure));
                }
            }
            lines.add(tr("status", this.schedulerStatus()));
            if (mouseY >= this.guiTop + 207) lines.add(this.feedbackText());
            if (mouseY < this.guiTop + 91 || mouseY >= this.guiTop + 204
                || mouseY >= this.guiTop + 111 && mouseY < this.guiTop + 123) {
                this.drawHoveringText(lines, mouseX, mouseY, this.fontRendererObj);
            }
        }
    }

    private String schedulerStatus() {
        final String status = this.state()
            .getString("status");
        return translatedOr("scheduler." + status, "scheduler.unknown");
    }

    @Override
    protected void mouseClicked(final int mouseX, final int mouseY, final int button) {
        // Keep text edits intact while their Apply/Save button processes this click.
        super.mouseClicked(mouseX, mouseY, button);
        this.period.mouseClicked(mouseX, mouseY, button);
        this.name.mouseClicked(mouseX, mouseY, button);
        this.priority.mouseClicked(mouseX, mouseY, button);
        this.storagePriority.mouseClicked(mouseX, mouseY, button);
        this.fillPercent.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    protected void keyTyped(final char character, final int key) {
        if (key != Keyboard.KEY_ESCAPE
            && (this.period.textboxKeyTyped(character, key) || this.name.textboxKeyTyped(character, key)
                || this.priority.textboxKeyTyped(character, key)
                || this.storagePriority.textboxKeyTyped(character, key)
                || this.fillPercent.textboxKeyTyped(character, key))) {
            return;
        }
        super.keyTyped(character, key);
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
        super.onGuiClosed();
    }

    private final class DriveButton extends GuiButton {

        private DriveButton(final int id, final int x, final int y, final int width, final int height,
            final String label) {
            super(id, GuiTransferDrive.this.guiLeft + x, GuiTransferDrive.this.guiTop + y, width, height, label);
        }

        @Override
        public void drawButton(final Minecraft minecraft, final int mouseX, final int mouseY) {
            if (!this.visible) return;
            this.field_146123_n = mouseX >= this.xPosition && mouseX < this.xPosition + this.width
                && mouseY >= this.yPosition
                && mouseY < this.yPosition + this.height;
            final boolean selected = this.id < DriveSlotLayout.GROUP_COUNT && this.id == GuiTransferDrive.this.state()
                .getInteger("page");
            final int fill = selected ? MachineGuiTheme.HEADER
                : !this.enabled ? MachineGuiTheme.SURFACE
                    : this.field_146123_n ? MachineGuiTheme.HOVER : MachineGuiTheme.CONTROL;
            final int color = selected ? MachineGuiTheme.WHITE
                : this.enabled ? MachineGuiTheme.TEXT : MachineGuiTheme.MUTED;
            drawRect(this.xPosition, this.yPosition, this.xPosition + this.width, this.yPosition + this.height, fill);
            final String label = minecraft.fontRenderer.trimStringToWidth(this.displayString, this.width - 4);
            minecraft.fontRenderer.drawString(
                label,
                this.xPosition + (this.width - minecraft.fontRenderer.getStringWidth(label)) / 2,
                this.yPosition + (this.height - 8) / 2,
                color);
        }
    }
}
