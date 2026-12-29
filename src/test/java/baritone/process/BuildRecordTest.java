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

package baritone.process;

import net.minecraft.SharedConstants;
import net.minecraft.core.Vec3i;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.Assert.*;

public class BuildRecordTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void setup() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void survivesARestart() throws IOException {
        Path path = folder.getRoot().toPath().resolve("lastbuild.txt");
        assertFalse(BuildRecord.load(path, Collections.emptyMap()).isPresent());
        BuildRecord.Options options = new BuildRecord.Options(Rotation.CLOCKWISE_90, Mirror.LEFT_RIGHT, Collections.emptyMap(), Collections.singletonMap(Blocks.OAK_PLANKS, Blocks.BIRCH_PLANKS));
        File file = new File(folder.getRoot(), "my house.litematic");
        new BuildRecord("my house", null, file, new Vec3i(-5, 64, 12), options).save(path);
        BuildRecord loaded = BuildRecord.load(path, Collections.emptyMap()).get();
        assertEquals("my house", loaded.name());
        assertEquals(file.getAbsoluteFile(), loaded.file());
        assertEquals(new Vec3i(-5, 64, 12), loaded.origin());
        assertEquals(options.swaps(), loaded.options().swaps());
        assertEquals(Rotation.CLOCKWISE_90, loaded.options().rotation());
        assertEquals(Mirror.LEFT_RIGHT, loaded.options().mirror());
    }

    @Test
    public void doesNotFailOnABrokenFile() throws IOException {
        Path path = folder.newFile().toPath();
        Files.write(path, Collections.singletonList("origin=1 2"));
        assertFalse(BuildRecord.load(path, Collections.emptyMap()).isPresent());
    }
}
