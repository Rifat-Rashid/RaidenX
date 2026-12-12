package com.genius.raidenx;

import com.badlogic.gdx.math.Affine2;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

import static org.junit.Assert.*;

public final class StageOneBossArtworkTest {
    private static JsonValue manifest() throws Exception {
        Path assets = Files.isDirectory(Path.of("assets")) ? Path.of("assets") : Path.of("core", "assets");
        return new JsonReader().parse(Files.readString(assets.resolve("stage1-boss-manifest.json")));
    }

    @Test public void allFourFeetStayUprightThroughBothDisplayLists() throws Exception {
        JsonValue data = manifest();
        StageOneBossArtwork art = new StageOneBossArtwork(data);
        for (int variant = 0; variant < 2; variant++) {
            int length = variant == 0 ? 501 : 629;
            assertEquals(length, data.require("tracks").require(variant == 0 ? "142" : "319").size);
            for (int frame = 1; frame <= length; frame++) {
                StageOneBossArtwork.Pose pose = art.pose(variant, frame);
                for (int leg = 0; leg < 4; leg++) {
                    Affine2 shaft = pose.shafts[leg], foot = pose.feet[leg];
                    // The JPEXS tweens retain up to .00351 of non-uniform scale and shear.
                    assertEquals(1, foot.m00, .004);
                    assertEquals(1, foot.m11, .004);
                    assertEquals(0, foot.m01, .004);
                    assertEquals(0, foot.m10, .004);
                    assertEquals(48, Math.hypot(foot.m02 - shaft.m02, foot.m12 - shaft.m12), .12);
                }
            }
        }
    }

    @Test public void matchesJpexsPlacementsIncludingTheRetreatAndSharedStance() throws Exception {
        StageOneBossArtwork art = new StageOneBossArtwork(manifest());
        assertEquals(65229 / 65536.0, art.scaleY, .000001);
        StageOneBossArtwork.Pose stance = art.pose(0, 161);
        assertSame(stance, art.pose(1, 112));
        assertNotSame(art.pose(0, 285), art.pose(1, 285));
        // Global registration points from depths 1, 7, 13, 19 and the lv1 matrix.
        double[][] points = {{48.9486, 56.6631}, {251.3691, 29.1105}, {211.8144, 223.0296}, {76.1884, 179.9736}};
        for (int i = 0; i < 4; i++) {
            assertEquals(points[i][0], 149.95 + stance.feet[i].m02, .001);
            assertEquals(points[i][1], (104.95 - stance.feet[i].m12) * art.scaleY, .001);
        }
        assertEquals(-15.0600, (73.05 - art.pose(0, 285).feet[0].m12) * art.scaleY, .001);
        assertEquals(-.25, art.turret.x, .0001);
        assertEquals(.15, art.turret.y, .0001);
    }

    @Test public void lightLoopsAndDefeatKeepsLegsUntilTheBaseFades() throws Exception {
        StageOneBossArtwork art = new StageOneBossArtwork(manifest());
        assertEquals(0, art.light(10));
        assertEquals(1, art.light(11));
        assertEquals(1, art.light(21));
        assertEquals(0, art.light(22));
        assertEquals(1, art.legOpacity(-1), 0);
        assertEquals(1, art.legOpacity(StageOneBossArtwork.FADE_START), 0);
        assertEquals(164 / 256f, art.legOpacity(StageOneBossArtwork.BASE_REMOVED), 0);
        assertEquals(0, art.legOpacity(StageOneBossArtwork.FADE_START + 25), 0);
        assertNotNull(art.gunBlast.pose(50));
        assertNull(art.gunBlast.pose(51));
        assertNull(art.baseBlast.pose(5));
        assertNotNull(art.baseBlast.pose(6));
    }
}
