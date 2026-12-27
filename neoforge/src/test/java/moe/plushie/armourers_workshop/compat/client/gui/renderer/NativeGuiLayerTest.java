package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.apple.library.coregraphics.CGGraphicsElement;
import com.apple.library.coregraphics.CGRect;
import moe.plushie.armourers_workshop.core.client.gui.element.ClipGuiElement;
import moe.plushie.armourers_workshop.core.client.gui.element.StateGuiElement;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.joml.Matrix3x2f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClipTest.check;

public class NativeGuiLayerTest {
    public static void main(String[] args) {
        var pose = new Matrix3x2f().translation(30, 20);
        var scissor = new ScreenRectangle(32, 18, 10, 7);
        var toast = new AbstractComposeGuiGraphicsState("toast", pose, 0, 0, 16, 16, 1, 0, scissor);
        pose.identity();
        check(toast.pose().m20() == 30 && toast.pose().m21() == 20, "GUI pose captured before extraction stack pops");
        check(toast.scissorArea() == scissor, "external GUI scissor passed to native blit");
        check(new ScreenRectangle(32, 20, 10, 5).equals(toast.bounds()), "visible bounds determine GUI layer");
        var background = layer(0);
        var foreground = layer(100);
        // NeoForge's PiP pool keys on the state object. A repeated name must not alias a target.
        check(new HashSet<>(List.of(background, foreground, layer(0))).size() == 3, "distinct states for simultaneous screen layers");
        var begin = ClipGuiElement.beginClipLayer(new CGRect(0, 0, 10, 10), 0);
        var end = ClipGuiElement.endClipLayer();
        CGGraphicsElement content = (stack, source) -> {};
        foreground.submit(begin, null);
        background.submit(begin, null);
        foreground.submit(content, null);
        background.submit(StateGuiElement.flush(), null);
        background.submit(end, null);
        foreground.submit(end, null);
        check(background.isEmpty(), "empty clipped background must not allocate a draw");
        var elements = new ArrayList<CGGraphicsElement>();
        foreground.forEach((snapshot, element) -> elements.add(element));
        check(elements.equals(List.of(begin, content, end)), "foreground clip survives empty background");
        System.out.println("PASS: simultaneous PiP layers and empty clip handling");
    }

    private static AbstractComposeGuiGraphicsState layer(int z) {
        return new AbstractComposeGuiGraphicsState("layer", new Matrix3x2f(), 0, 0, 16, 16, 1, z);
    }
}
