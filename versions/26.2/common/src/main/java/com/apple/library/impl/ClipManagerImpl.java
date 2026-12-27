package com.apple.library.impl;

import com.apple.library.coregraphics.CGRect;
import moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClip;

import java.util.List;

public class ClipManagerImpl {
    public void addClipPath(CGRect box, List<CGRect> corners) {
        float radius = corners == null || corners.isEmpty() ? 0 : Math.abs(corners.getFirst().width());
        NativeGuiClip.push(box.x(), box.y(), box.width(), box.height(), radius);
    }

    public void removeClipPath() {
        NativeGuiClip.pop();
    }
}
