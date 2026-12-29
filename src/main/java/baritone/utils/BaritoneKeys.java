/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

import baritone.Baritone;
import baritone.api.BaritoneAPI;
import baritone.process.BuildPreview;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.util.Arrays;

/**
 * Our keys in the game's controls menu
 */
public final class BaritoneKeys {

    public static final KeyMapping OPEN_SCREEN = new KeyMapping("Open Baritone", InputConstants.KEY_H, KeyMapping.Category.MISC);

    private BaritoneKeys() {}

    /**
     * @return the same keys with ours added
     */
    public static KeyMapping[] addTo(KeyMapping[] keys) {
        if (Arrays.asList(keys).contains(OPEN_SCREEN)) {
            return keys;
        }
        KeyMapping[] more = Arrays.copyOf(keys, keys.length + 1);
        more[keys.length] = OPEN_SCREEN;
        return more;
    }

    private static BuildPreview preview() {
        return ((Baritone) BaritoneAPI.getProvider().getPrimaryBaritone()).getBuildPreview();
    }

    /**
     * @return whether we used it for something, so that the game shouldn't
     */
    public static boolean pressed(int key, int action) {
        return action != InputConstants.RELEASE && Minecraft.getInstance().gui.screen() == null && preview().keyPressed(key, action != InputConstants.PRESS);
    }

    public static void tick(Minecraft mc) {
        while (OPEN_SCREEN.consumeClick()) {
            if (mc.player != null && mc.gui.screen() == null) {
                mc.gui.setScreen(new BaritoneScreen());
            }
        }
        preview().tick();
    }
}
