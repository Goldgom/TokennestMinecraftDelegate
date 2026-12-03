package top.goldgom.aibotassist.client;

import net.minecraft.client.gui.GuiGraphics;

public interface GuideScene {
    void advance();
    void seek(int time);
    int time();
    int duration();
    void draw(GuiGraphics g, int width, int height, float delta);
    void close();
}
