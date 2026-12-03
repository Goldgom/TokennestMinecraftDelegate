package top.goldgom.aibotassist.client;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import top.goldgom.aibotassist.AIBotAssist;
import top.goldgom.aibotassist.AgentSkills;

public final class SettingsScreen extends Screen implements ImeManagedScreen {
    private static final String[] TAB_KEYS = {
        "tab_connect", "tab_skills", "tab_build", "tab_ui", "tab_advanced", "tab_server", "tab_extensions"
    };
    private final Screen parent;
    private final InputMethodOverlay ime = new InputMethodOverlay();

    private String aiName, runnerValue, runtimeValue, imeMode, blockLimit;
    private EditBox nameField, runnerField, runtimeField, blockLimitField;
    private int page, startY, rowStep, panelLeft, panelRight, left, formWidth;
    private int tabWidth;
    private boolean hudEnabled;
    private double hudOpacity;
    private boolean visualCalibration;
    private boolean skillsEnabled;
    private boolean autoSkillMatch;
    private final Set<String> disabledSkills = new LinkedHashSet<>();
    private List<AgentSkills.SkillMeta> discoveredSkills = List.of();
    private int skillPage, extensionPage;
    private final Set<String> disabledExtensions = new LinkedHashSet<>();
    private String hoveredSkillDesc = "";
    private String apiRevision = "";
    private AbstractButton survivalMode, starterChoiceBtn;
    private Component status = tr("initial");

    private static Component tr(String key, Object... args) {
        return Component.translatable("aibotassist.settings." + key, args);
    }

    void reopenProfile() {
        var replacement=new SettingsScreen(parent);
        replacement.page=page;
        minecraft.setScreen(replacement);
    }
    public SettingsScreen(Screen parent) {
        super(Component.literal(AIBotAssist.PRODUCT_NAME));
        this.parent = parent;
        ClientSettings s = ClientMod.settings;
        s.ensureProvidersInitialized();
        aiName = s.name;
        runnerValue = s.piExecutable;
        runtimeValue = s.piRuntime;
        imeMode = s.imeMode == null || s.imeMode.isBlank() ? "system" : s.imeMode;
        hudEnabled = s.hudEnabled;
        hudOpacity = s.hudOpacity;
        blockLimit = Integer.toString(s.blockLimit);
        visualCalibration = s.visualCalibration;
        skillsEnabled = s.skillsEnabled;
        autoSkillMatch = s.autoSkillMatch;
        disabledExtensions.addAll(s.disabledExtensions);
        if (s.disabledSkills != null) disabledSkills.addAll(s.disabledSkills);
    }

    private void capture() {
        if (nameField != null) aiName = nameField.getValue();
        if (runnerField != null) runnerValue = runnerField.getValue();
        if (runtimeField != null) runtimeValue = runtimeField.getValue();
        if (blockLimitField != null) blockLimit = blockLimitField.getValue();
    }

    @Override
    protected void init() {
        apiRevision = ClientServerApi.policy().revision();
        ime.flushActiveCompositionToBox();
        capture();
        ime.clearRegistrations();
        nameField = null;
        runnerField = null;
        runtimeField = null;
        blockLimitField = null;

        int panelWidth = Math.min(520, width - 16);
        panelLeft = (width - panelWidth) / 2;
        panelRight = panelLeft + panelWidth;
        formWidth = Math.min(484, panelWidth - 24);
        left = (width - formWidth) / 2;
        startY = 48;
        rowStep = Math.max(21, Math.min(27, (height - 132) / 5));

        tabWidth = formWidth / TAB_KEYS.length;
        for (int tab = 0; tab < TAB_KEYS.length; tab++) {
            final int selected = tab;
            int w = (tab == TAB_KEYS.length - 1) ? (formWidth - tab * tabWidth) : (tabWidth - 2);
            var tabBtn = new AgentUi.CyberButton(
                left + tab * tabWidth, 24, w, 18, tr(TAB_KEYS[tab]),
                page == tab ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_BLUE,
                () -> {
                    capture();
                    page = selected;
                    rebuildWidgets();
                });
            tabBtn.active = (page != tab);
            addRenderableWidget(tabBtn);
        }

        switch (page) {
            case 0 -> initConnectionTab();
            case 1 -> initSkillsTab();
            case 2 -> initBuildTab();
            case 3 -> initUiTab();
            case 4 -> initAdvancedTab();
            case 5 -> initServerTab();
            case 6 -> initExtensionsTab();
        }

        int buttonWidth = (formWidth - 6) / 2;
        addRenderableWidget(new AgentUi.CyberButton(left, height - 26, buttonWidth, 18, tr("done"), AgentUi.ACCENT_GREEN, () -> {
            if (!save()) return;
            onClose();
            ClientMod.say(Component.translatable("aibotassist.settings.saved_chat", ClientMod.settings.name).getString());
        }));
        addRenderableWidget(new AgentUi.CyberButton(left + buttonWidth + 6, height - 26, buttonWidth, 18, tr("cancel"), 0xFF7D95AF, this::onClose));
    }

    private void initConnectionTab() {
        boolean shared = ClientServerApi.shared();
        int labelWidth = Math.min(96, formWidth / 3);
        int pillW = 26;

        nameField = new EditBox(font, left + labelWidth, startY, formWidth - labelWidth - pillW - 3, 18, tr("name"));
        nameField.setMaxLength(24);
        nameField.setValue(aiName);
        ime.register(nameField, false);
        ime.setModePillBounds(left + formWidth - pillW, startY, pillW, 18);
        addRenderableWidget(nameField);

        boolean compact = height < 268;
        int btnRow1Y = compact ? (startY + 56) : (startY + 62);
        int btnRow2Y = btnRow1Y + (compact ? 20 : 22);
        int halfW = (formWidth - 6) / 2;

        addRenderableWidget(new AgentUi.CyberButton(
            left, btnRow1Y, halfW, 18, Component.translatable("aibotassist.connect.btn_tokennest"), AgentUi.ACCENT_GREEN, () -> {
                save();
                minecraft.setScreen(new TokenNestConnectScreen(this));
            })).active = !shared;

        addRenderableWidget(new AgentUi.CyberButton(
            left + halfW + 6, btnRow1Y, formWidth - halfW - 6, 18, Component.translatable("aibotassist.connect.btn_custom_api"), AgentUi.ACCENT_BLUE, () -> {
                save();
                ClientSettings.ProviderProfile active = ClientMod.settings.activeProvider();
                String editId = active.isTokenNest() ? null : active.id;
                minecraft.setScreen(new CustomApiConnectScreen(this, editId));
            })).active = !shared;

        int providerCount = ClientMod.settings.providers == null ? 1 : ClientMod.settings.providers.size();
        addRenderableWidget(new AgentUi.CyberButton(
            left, btnRow2Y, halfW, 18, Component.translatable("aibotassist.connect.manage_providers_count", providerCount), 0xFF56CFF5, () -> {
                save();
                minecraft.setScreen(new ConnectionConfigScreen(this));
            }));

        final AgentUi.CyberButton[] testHolder = new AgentUi.CyberButton[1];
        testHolder[0] = addRenderableWidget(new AgentUi.CyberButton(
            left + halfW + 6, btnRow2Y, formWidth - halfW - 6, 18, tr("test_conn"), 0xFFF2C97D, () -> {
                if (!save()) return;
                testHolder[0].active = false;
                status = tr("testing_conn");
                ClientMod.testConnection(probe -> {
                    testHolder[0].active = true;
                    status = probe.catalogSupported()
                        ? tr("test_ok", probe.latencyMs(), probe.modelCount(), probe.protocol())
                        : tr("test_ok_custom", probe.latencyMs(), probe.activeModel(), probe.protocol());
                }, err -> {
                    testHolder[0].active = true;
                    status = Component.literal(err);
                });
            }));

        int btnRow3Y = btnRow2Y + (compact ? 20 : 22);
        if (btnRow3Y + 18 <= height - 56) {
            final AgentUi.CyberButton[] hudBtn = new AgentUi.CyberButton[1];
            if (HandbookClient.available()) {
                hudBtn[0] = addRenderableWidget(new AgentUi.CyberButton(
                    left, btnRow3Y, halfW, 18, hudLabel(), 0xFF9B8CFF, () -> {
                        hudEnabled = !hudEnabled;
                        hudBtn[0].setMessage(hudLabel());
                    }));
                addRenderableWidget(new AgentUi.CyberButton(
                    left + halfW + 6, btnRow3Y, formWidth - halfW - 6, 18, tr("open_handbook"), 0xFF56E0C8, () -> {
                        save();
                        HandbookClient.open();
                    }));
            } else {
                hudBtn[0] = addRenderableWidget(new AgentUi.CyberButton(
                    left, btnRow3Y, formWidth, 18, hudLabel(), 0xFF9B8CFF, () -> {
                        hudEnabled = !hudEnabled;
                        hudBtn[0].setMessage(hudLabel());
                    }));
            }
        }
    }

    private void initExtensionsTab() {
        var rows=new TreeMap<String,List<String>>();
        var labels=new HashMap<String,String>();
        for(var ext:top.goldgom.aibotassist.api.client.AgentClientExtensions.installed()){
            labels.put(ext.modId(),ext.title()+" · "+tr(ext.builtin()?"skill_builtin":"extension_api").getString());
            var details=rows.computeIfAbsent(ext.modId(),ignored->new ArrayList<>());
            details.addAll(ext.skills().keySet());details.addAll(ext.cards().keySet());details.addAll(ext.operations().keySet());
            if (!ext.words().isEmpty()) details.add(String.join(" · ", ext.words().stream()
                .map(top.goldgom.aibotassist.api.client.InputWord::text).distinct().limit(5).toList()));
        }
        ClientServerApi.extensions.keySet().forEach(id->rows.computeIfAbsent(id.split(":",2)[0],ignored->new ArrayList<>()).add(id+" (server)"));
        var ids=List.copyOf(rows.keySet());
        int visible=Math.max(1,(height-startY-66)/23);
        int pages=Math.max(1,(ids.size()+visible-1)/visible);
        extensionPage=Math.clamp(extensionPage,0,pages-1);
        for(int i=0;i<visible && extensionPage*visible+i<ids.size();i++){
            String id=ids.get(extensionPage*visible+i);
            String label=labels.getOrDefault(id,id+" · Server API");
            var caption=Component.literal((disabledExtensions.contains(id)?"[  ] ":"[✓] ")+label+"  ("+id+")");
            addRenderableWidget(Button.builder(caption,b->{
                if(!disabledExtensions.remove(id))disabledExtensions.add(id);
                rebuildWidgets();
            }).bounds(left,startY+i*23,formWidth,20)
                .tooltip(Tooltip.create(Component.literal(String.join("\n",rows.get(id))))).build());
        }
        if(ids.isEmpty()) status=tr("extensions_empty");
        if(pages>1){
            int y=startY+visible*23;
            addRenderableWidget(Button.builder(Component.literal("◀"),b->{extensionPage--;rebuildWidgets();}).bounds(left,y,40,18).build()).active=extensionPage>0;
            addRenderableWidget(Button.builder(Component.literal("▶"),b->{extensionPage++;rebuildWidgets();}).bounds(left+formWidth-40,y,40,18).build()).active=extensionPage<pages-1;
        }
    }

    private void initSkillsTab() {
        discoveredSkills = AgentSkills.discover(ClientSettings.customSkillsDirOrNull());
        int thirdW = (formWidth - 8) / 3;
        addRenderableWidget(Button.builder(skillsMasterLabel(), b -> {
            skillsEnabled = !skillsEnabled;
            b.setMessage(skillsMasterLabel());
            rebuildWidgets();
        }).bounds(left, startY, thirdW, 18).build());

        Button autoBtn = addRenderableWidget(Button.builder(skillsAutoLabel(), b -> {
            autoSkillMatch = !autoSkillMatch;
            b.setMessage(skillsAutoLabel());
        }).bounds(left + thirdW + 4, startY, thirdW, 18).build());
        autoBtn.active = skillsEnabled;

        addRenderableWidget(Button.builder(tr("skills_open_dir"), b -> {
            try {
                Path dir = ClientSettings.customSkillsDir();
                Files.createDirectories(dir);
                Util.getPlatform().openPath(dir);
                status = tr("skills_dir_opened");
            } catch (Exception e) {
                status = tr("skills_dir_error");
            }
        }).bounds(left + (thirdW + 4) * 2, startY, formWidth - (thirdW + 4) * 2, 18).build());

        int listTop = startY + 24;
        int availableH = Math.max(44, (height - 58) - listTop);
        boolean needPaging = discoveredSkills.size() * 21 > availableH;
        int maxRows = Math.max(2, (availableH - (needPaging ? 20 : 0)) / 21);
        int totalPages = Math.max(1, (discoveredSkills.size() + maxRows - 1) / maxRows);
        skillPage = Math.max(0, Math.min(skillPage, totalPages - 1));

        for (int row = 0; row < maxRows && skillPage * maxRows + row < discoveredSkills.size(); row++) {
            AgentSkills.SkillMeta skill = discoveredSkills.get(skillPage * maxRows + row);
            boolean itemOn = !disabledSkills.contains(skill.name());
            String tag = skill.name().contains(":") ? tr(top.goldgom.aibotassist.api.client.AgentClientExtensions.owner(skill.name()).builtin()?"skill_builtin":"extension_api").getString() : skill.builtin() ? tr("skill_builtin").getString() : tr("skill_custom").getString();
            Component rowLabel = Component.literal((itemOn ? "[✓] " : "[  ] ") + skill.title() + "  (" + skill.name() + " · " + tag + ")");
            Button rowBtn = Button.builder(rowLabel, b -> {
                if (disabledSkills.contains(skill.name())) disabledSkills.remove(skill.name());
                else disabledSkills.add(skill.name());
                hoveredSkillDesc = skill.description();
                status = Component.literal(skill.title() + "：" + skill.description());
                rebuildWidgets();
            }).bounds(left, listTop + row * 21, formWidth, 19).build();
            rowBtn.active = skillsEnabled;
            addRenderableWidget(rowBtn);
        }

        if (totalPages > 1) {
            int navY = listTop + maxRows * 21 + 1;
            Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
                skillPage = Math.max(0, skillPage - 1);
                rebuildWidgets();
            }).bounds(left, navY, 36, 17).build());
            prev.active = skillPage > 0;

            Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
                skillPage = Math.min(totalPages - 1, skillPage + 1);
                rebuildWidgets();
            }).bounds(left + formWidth - 36, navY, 36, 17).build());
            next.active = skillPage + 1 < totalPages;
        }
    }

    private void initBuildTab() {
        blockLimitField = new EditBox(font, left + formWidth / 2, startY, formWidth / 2, 18, tr("block_limit"));
        blockLimitField.setMaxLength(10);
        blockLimitField.setFilter(value -> value.matches("[0-9]*"));
        blockLimitField.setValue(blockLimit);
        ime.register(blockLimitField, true);
        addRenderableWidget(blockLimitField);

        addRenderableWidget(Button.builder(tr("unlimited"), b -> {
            blockLimit = "0";
            blockLimitField.setValue(blockLimit);
        }).bounds(left, startY + 24, formWidth / 2 - 3, 18).build());

        addRenderableWidget(Button.builder(tr("preset_4096"), b -> {
            blockLimit = "4096";
            blockLimitField.setValue(blockLimit);
        }).bounds(left + formWidth / 2 + 3, startY + 24, formWidth / 2 - 3, 18).build());

        addRenderableWidget(Button.builder(calibrationLabel(), b -> {
            visualCalibration = !visualCalibration;
            b.setMessage(calibrationLabel());
        }).bounds(left, startY + 48, formWidth, 18).build());
    }

    private void initUiTab() {
        final AgentUi.CyberButton[] hudBtn = new AgentUi.CyberButton[1];
        hudBtn[0] = addRenderableWidget(new AgentUi.CyberButton(left, startY, formWidth, 18, hudLabel(), AgentUi.ACCENT_GREEN, () -> {
            hudEnabled = !hudEnabled;
            hudBtn[0].setMessage(hudLabel());
        }));

        addRenderableWidget(new AbstractSliderButton(left, startY + 24, formWidth, 18, Component.empty(), (hudOpacity - 0.15) / 0.70) {
            {
                updateMessage();
            }

            @Override
            protected void updateMessage() {
                setMessage(Component.translatable("aibotassist.settings.hud_opacity", Math.round((0.15 + value * 0.70) * 100)));
            }

            @Override
            protected void applyValue() {
                hudOpacity = 0.15 + value * 0.70;
            }
        });

        final AgentUi.CyberButton[] imeBtn = new AgentUi.CyberButton[1];
        imeBtn[0] = addRenderableWidget(new AgentUi.CyberButton(left, startY + 48, formWidth, 18, imeModeLabel(), AgentUi.ACCENT_BLUE, () -> {
            imeMode = switch (imeMode) {
                case "builtin" -> "system";
                case "system" -> "en";
                default -> "builtin";
            };
            InputMethodOverlay.setConfiguredMode(InputMethodOverlay.Mode.fromId(imeMode));
            imeBtn[0].setMessage(imeModeLabel());
        }));
    }

    private void initAdvancedTab() {
        int labelWidth = Math.min(116, formWidth / 3);
        runnerField = new EditBox(font, left + labelWidth, startY, formWidth - labelWidth, 18, tr("runner"));
        runnerField.setMaxLength(250);
        runnerField.setValue(runnerValue);
        ime.register(runnerField, true);
        addRenderableWidget(runnerField);

        runtimeField = new EditBox(font, left + labelWidth, startY + rowStep, formWidth - labelWidth, 18, tr("runtime"));
        runtimeField.setMaxLength(500);
        runtimeField.setValue(runtimeValue);
        runtimeField.setHint(tr("runtime_placeholder"));
        ime.register(runtimeField, true);
        addRenderableWidget(runtimeField);
    }

    private void initServerTab() {
        addRenderableWidget(new AgentUi.CyberButton(left, startY + 28, formWidth, 20, ServerApiScreen.tr("title"), AgentUi.ACCENT_BLUE, () -> {
            capture();
            minecraft.setScreen(new ServerApiScreen(this));
        })).active = ClientServerApi.serverPresent();

        survivalMode = addRenderableWidget(new AgentUi.CyberButton(left, startY + 52, formWidth, 20, survivalLabel(), AgentUi.ACCENT_GREEN, () -> {
            capture();
            minecraft.setScreen(new GameModeScreen(this));
        }));
        survivalMode.active = ClientServerApi.serverPresent();

        starterChoiceBtn = addRenderableWidget(new AgentUi.CyberButton(left, startY + 76, formWidth, 20, starterChoiceLabel(), 0xFF56E0C8, () -> {
            if (minecraft.player != null) {
                minecraft.player.connection.sendCommand("aibot starter_choice " + (ClientMod.starterChoiceEnabled ? "off" : "on"));
            }
        }));
        starterChoiceBtn.active = ClientServerApi.serverPresent() && ClientServerApi.policy().canManage();

        // Strictly hidden in Simple and Normal modes; shown only in Hard mode.
        if (ClientMod.showServerStatusUi()) {
            addRenderableWidget(new AgentUi.CyberButton(left, startY + 100, formWidth, 20, Component.translatable("aibotassist.settings.server_status_btn"), 0xFFF2C97D, () -> {
                capture();
                status = tr("loading_server_status");
                ClientMod.openServerStatus(this, err -> status = Component.literal(err).withStyle(ChatFormatting.RED));
            }));
        }
    }

    private static Component survivalLabel() {
        return Component.translatable("aibotassist.survival.tier" + ClientMod.survivalTier);
    }

    private static Component starterChoiceLabel() {
        return tr(ClientMod.starterChoiceEnabled ? "starter_choice_on" : "starter_choice_off");
    }

    private Component skillsMasterLabel() {
        return tr(skillsEnabled ? "skills_on" : "skills_off");
    }

    private Component skillsAutoLabel() {
        return tr(autoSkillMatch ? "skills_auto_on" : "skills_auto_off");
    }

    private Component calibrationLabel() {
        return tr(visualCalibration ? "calibration_on" : "calibration_off");
    }

    private Component hudLabel() {
        return tr(hudEnabled ? "hud_enabled" : "hud_disabled");
    }

    private Component imeModeLabel() {
        imeMode = InputMethodOverlay.configuredMode().id;
        String modeNameKey = switch (imeMode) {
            case "system" -> "ime_system";
            case "en" -> "ime_en";
            default -> "ime_builtin";
        };
        return Component.translatable("aibotassist.settings.ime_mode", tr(modeNameKey));
    }

    private boolean save() {
        ime.flushActiveCompositionToBox();
        capture();
        try {
            ClientSettings s = AIBotAssist.JSON.fromJson(AIBotAssist.JSON.toJson(ClientMod.settings), ClientSettings.class);
            s.ensureProvidersInitialized();
            s.name = aiName.trim();
            s.piExecutable = runnerValue.trim();
            s.piRuntime = runtimeValue.trim();
            s.imeMode = InputMethodOverlay.configuredMode().id;
            s.hudEnabled = hudEnabled;
            s.hudOpacity = hudOpacity;
            s.blockLimit = blockLimit.isBlank() ? 0 : Integer.parseInt(blockLimit);
            s.visualCalibration = visualCalibration;
            s.skillsEnabled = skillsEnabled;
            s.autoSkillMatch = autoSkillMatch;
            s.disabledSkills = new ArrayList<>(disabledSkills);
            s.disabledExtensions = new ArrayList<>(disabledExtensions);
            s.applyActiveProviderToTopLevel();
            s.save();
            ClientMod.settings = s;
            top.goldgom.aibotassist.api.client.AgentClientExtensions.setDisabled(s.disabledExtensions);
            status = tr("saved");
            return true;
        } catch (Exception e) {
            status = tr("error");
            return false;
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.renderBackground(graphics, mouseX, mouseY, delta);
        AgentUi.drawPanel(graphics, panelLeft, 6, panelRight, height - 6);
        int selectedX = left + page * tabWidth;
        int selectedW = (page == TAB_KEYS.length - 1) ? (formWidth - page * tabWidth) : (tabWidth - 2);
        graphics.fill(selectedX, 42, selectedX + selectedW, 44, AgentUi.ACCENT_BLUE);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        super.render(g, mx, my, dt);

        int titleW = font.width(title);
        int titleX = (width - (titleW + 20)) / 2;
        AgentUi.drawBrandLogo(g, titleX, 8, 1, AgentUi.currentBrandState());
        g.drawString(font, title, titleX + 20, 11, AgentUi.TEXT_PRIMARY);

        if (page == 0) {
            g.drawString(font, tr("name"), left, startY + 5, AgentUi.TEXT_PRIMARY);

            // Active connection summary card
            boolean compact = height < 268;
            int cardTop = startY + (compact ? 22 : 24);
            int cardH = compact ? 30 : 33;
            g.fill(left, cardTop, left + formWidth, cardTop + cardH, 0xA80F1B2B);
            int accent = AgentUi.isReady() ? AgentUi.ACCENT_GREEN
                : (AgentUi.isConnectionConfigured() ? 0xFF7CCBFF : AgentUi.ACCENT_AMBER);
            g.fill(left, cardTop, left + 2, cardTop + cardH, accent);
            g.fill(left + 2, cardTop, left + formWidth, cardTop + 1, 0x503A5A7C);
            g.fill(left + 2, cardTop + cardH - 1, left + formWidth, cardTop + cardH, 0x503A5A7C);

            if (ClientServerApi.shared()) {
                AgentUi.drawClipped(g, ServerApiScreen.tr("shared").copy().withStyle(ChatFormatting.BOLD),
                    left + 8, cardTop + 4, formWidth - 16, AgentUi.TEXT_PRIMARY);
                AgentUi.drawClipped(g, ServerApiScreen.tr("shared_hint").copy().append(" " + ClientServerApi.policy().model()),
                    left + 8, cardTop + 16, formWidth - 16, AgentUi.TEXT_MUTED);
            } else {
                ClientSettings.ProviderProfile active = ClientMod.settings.activeProvider();
                String head = Component.translatable("aibotassist.connect.current_provider_label", active.label).getString();
                AgentUi.drawClipped(g, Component.literal(head).withStyle(ChatFormatting.BOLD),
                    left + 8, cardTop + 4, formWidth - 16, AgentUi.TEXT_PRIMARY);
                String modelText = (active.model == null || active.model.isBlank())
                    ? Component.translatable("aibotassist.connect.no_model_yet").getString()
                    : active.model;
                String authText = tr(ClientMod.connection.authStatus()).getString();
                String sub = active.baseUrl + " · " + modelText + " · " + authText;
                AgentUi.drawClipped(g, Component.literal(sub), left + 8, cardTop + 17, formWidth - 16, AgentUi.TEXT_MUTED);
            }
        } else if (page == 1) {
            String summary = hoveredSkillDesc.isBlank() ? tr("skills_hint").getString() : hoveredSkillDesc;
            int descY = height - 68;
            if (descY > startY + 46) {
                AgentUi.drawClipped(g, Component.literal(summary), left, descY, formWidth, AgentUi.TEXT_MUTED);
            }
        } else if (page == 2) {
            g.drawString(font, tr("block_limit"), left, startY + 5, AgentUi.TEXT_PRIMARY);
            g.drawWordWrap(font, tr("build_hint"), left, startY + 74, formWidth, AgentUi.TEXT_MUTED);
        } else if (page == 3) {
            g.drawWordWrap(font, Component.translatable("aibotassist.settings.hud_hint", ClientMod.CHAT_KEY.getTranslatedKeyMessage()),
                left, startY + 72, formWidth, AgentUi.TEXT_MUTED);
        } else if (page == 4) {
            g.drawString(font, tr("runner"), left, startY + 5, AgentUi.TEXT_PRIMARY);
            g.drawString(font, tr("runtime"), left, startY + rowStep + 5, AgentUi.TEXT_PRIMARY);
            g.drawWordWrap(font, tr("runtime_hint"), left, startY + 2 * rowStep + 8, formWidth, AgentUi.TEXT_MUTED);
        } else if (page == 5) {
            g.drawWordWrap(font, ServerApiScreen.tr(ClientServerApi.shared() ? "shared_hint" : "independent_hint"),
                left, startY + 4, formWidth, AgentUi.TEXT_MUTED);
        }

        Component readiness = ClientServerApi.shared()
            ? ServerApiScreen.tr("shared")
            : ClientMod.connection.ready()
                ? (ClientMod.settings.model.isBlank() ? tr("model_missing") : tr("model_ready").copy().append(ClientMod.settings.model))
                : tr(ClientMod.connection.authStatus());
        int barColor = AgentUi.isReady() ? AgentUi.ACCENT_GREEN : AgentUi.ACCENT_AMBER;
        g.fill(left, height - 51, left + 3, height - 31, barColor);
        g.drawWordWrap(font, readiness.copy().append(" · ").append(status), left + 7, height - 50, formWidth - 7, AgentUi.TEXT_MUTED);
        ime.render(g, font, width, height, mx, my, getFocused());
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (ime.onMouseClicked(getFocused(), mouseX, mouseY, button, () -> {
            if (nameField != null && nameField.visible) setFocused(nameField);
        })) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (ime.onKeyPressed(getFocused(), key, scan, modifiers)) {
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if (ime.onKeyReleased(getFocused(), key, scan, modifiers)) {
            return true;
        }
        return super.keyReleased(key, scan, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (ime.onCharTyped(getFocused(), codePoint, modifiers)) {
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (ime.onMouseScrolled(mouseX, mouseY, vertical)) {
            return true;
        }
        if (page == 1 && discoveredSkills.size() > 2) {
            int listTop = startY + 24;
            int availableH = Math.max(44, (height - 58) - listTop);
            int maxRows = Math.max(2, (availableH - 20) / 21);
            int totalPages = Math.max(1, (discoveredSkills.size() + maxRows - 1) / maxRows);
            if (totalPages > 1) {
                skillPage = Math.max(0, Math.min(totalPages - 1, skillPage + (vertical < 0 ? 1 : -1)));
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (page == 5) {
            if (survivalMode != null) survivalMode.setMessage(survivalLabel());
            if (starterChoiceBtn != null) {
                starterChoiceBtn.setMessage(starterChoiceLabel());
                starterChoiceBtn.active = ClientServerApi.serverPresent() && ClientServerApi.policy().canManage();
            }
        }
        if (!apiRevision.equals(ClientServerApi.policy().revision())) {
            capture();
            rebuildWidgets();
        }
    }

    @Override
    public void removed() {
        ime.onScreenRemoved();
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
