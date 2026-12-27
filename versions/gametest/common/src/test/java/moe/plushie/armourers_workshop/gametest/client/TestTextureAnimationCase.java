package moe.plushie.armourers_workshop.gametest.client;

import moe.plushie.armourers_workshop.core.client.texture.TextureAnimationController;
import moe.plushie.armourers_workshop.core.skin.texture.SkinTextureAnimation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class TestTextureAnimationCase {

    @Test
    public void testBackAndForthSingleFrame() {
        var animation = new TextureAnimationController(1000, 1, SkinTextureAnimation.Mode.BACK_AND_FORTH);
        assertEquals(0f, animation.getTextureMatrix(0).m31);
        assertEquals(0f, animation.getTextureMatrix(1).m31);
    }

    @Test
    public void testBackAndForthWithoutRepeatingEndpoints() {
        checkFrames(2, 0, 1, 0, 1, 0);
        checkFrames(3, 0, 1, 2, 1, 0, 1, 2, 1, 0);
        checkFrames(4, 0, 1, 2, 3, 2, 1, 0, 1, 2, 3, 2, 1, 0);
    }

    private void checkFrames(int count, int... frames) {
        var animation = new TextureAnimationController(1000, count, SkinTextureAnimation.Mode.BACK_AND_FORTH);
        for (int i = 0; i < frames.length; ++i) {
            assertEquals(frames[i] / (float) count, animation.getTextureMatrix(i).m31, count + " frames at second " + i);
        }
    }
}
