package top.goldgom.aibotassist.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class GameModeScreen extends Screen {
    private final Screen parent;
    GameModeScreen(Screen parent) { super(Component.translatable("aibotassist.mode.title")); this.parent=parent; }
    private int left, row, top, labelWidth, panelWidth;
    @Override protected void init() {
        panelWidth = Math.min(600,width-20);
        labelWidth = Math.min(135,panelWidth/3);
        left = (width-panelWidth)/2;
        row = Math.min(64,(height-55)/3);
        top = (height-3*row)/2;
        for (int mode=1;mode<=3;mode++) {
            int target=mode;
            var button=Button.builder(Component.translatable("aibotassist.survival.tier"+mode), b -> {
                minecraft.player.connection.sendCommand("aibot survival tier "+target); onClose();
            }).bounds(left,top+(mode-1)*row,labelWidth,20).build();
            button.active=mode!=ClientMod.survivalTier && ClientServerApi.policy().canManage();
            addRenderableWidget(button);
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), b -> onClose())
            .bounds(width/2-40,height-23,80,20).build());
    }
    @Override public void render(GuiGraphics g,int mx,int my,float tick) {
        super.render(g,mx,my,tick);
        g.drawCenteredString(font,title,width/2,Math.max(3,top-18),0xffffff);
        for (int i=0;i<3;i++) g.drawWordWrap(font,Component.translatable("aibotassist.mode.desc"+(i+1)),
            left+labelWidth+8,top+i*row+2,panelWidth-labelWidth-8,0xd4dce4);
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
