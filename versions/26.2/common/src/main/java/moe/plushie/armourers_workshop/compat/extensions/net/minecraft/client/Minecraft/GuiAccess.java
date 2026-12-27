package moe.plushie.armourers_workshop.compat.extensions.net.minecraft.client.Minecraft;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.Nullable;

import manifold.ext.rt.api.Extension;
import manifold.ext.rt.api.This;

@Extension
public class GuiAccess {

    public static void setScreen(@This Minecraft minecraft, @Nullable Screen screen) {
        minecraft.gui.setScreen(screen);
    }

    public static ToastManager getToastManager(@This Minecraft minecraft) {
        return minecraft.gui.toastManager();
    }
}
