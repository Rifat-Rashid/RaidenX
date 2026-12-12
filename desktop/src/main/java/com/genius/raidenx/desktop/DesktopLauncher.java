package com.genius.raidenx.desktop;

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application;
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration;
import com.genius.raidenx.RaidenXGame;

public final class DesktopLauncher {
    private DesktopLauncher() {
    }

    public static void main(String[] args) {
        Lwjgl3ApplicationConfiguration config = new Lwjgl3ApplicationConfiguration();
        config.setTitle("RaidenX");
        config.setWindowedMode(600, 700);
        config.useVsync(true);
        new Lwjgl3Application(new RaidenXGame(false), config);
    }
}
