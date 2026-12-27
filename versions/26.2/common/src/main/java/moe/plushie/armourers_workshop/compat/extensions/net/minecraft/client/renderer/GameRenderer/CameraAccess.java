package moe.plushie.armourers_workshop.compat.extensions.net.minecraft.client.renderer.GameRenderer;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;

import manifold.ext.rt.api.Extension;
import manifold.ext.rt.api.This;

@Extension
public class CameraAccess {

    public static Camera getMainCamera(@This GameRenderer renderer) {
        return renderer.mainCamera();
    }
}
