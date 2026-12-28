package app.satr;

import static org.junit.Assert.*;

import android.graphics.fonts.Font;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Repeated visits to recycled rows must not reuse another row's matches or positions. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MatcherPerfTest {
    @Test public void repeatedWordsKeepTheirCurrentContext() throws Exception {
        Rules rules = SatrTest.rules("secret\nsecret friend\nsecret friend today\nابن كلب\n", false);
        for (int i = 0; i < 3; i++) {
            assertEquals("###################", SatrTest.covered(rules, "secret friend today"));
            assertEquals("######, friend today", SatrTest.covered(rules, "secret, friend today"));
            assertEquals("a #############\ntoday", SatrTest.covered(rules, "a secret_friend\ntoday"));
            assertEquals("######### هنا", SatrTest.covered(rules, "ابن الكلب هنا"));
            assertEquals("ابن والكلب", SatrTest.covered(rules, "ابن والكلب"));
        }
    }

    @Test public void reloadAndClearPreserveOnlyCurrentRules() throws Exception {
        Font font = new Font.Builder(RuntimeEnvironment.getApplication().getAssets(), "Sater.ttf").build();
        Matcher matcher = new Matcher(font, SatrTest.rules("? secret\n", false, "this shit"));
        assertEquals(0, matcher.find("").length);
        assertArrayEquals(new int[] {7, 16}, matcher.find("secret this shit"));
        matcher.rules = SatrTest.rules("? secret\n", true);
        assertArrayEquals(new int[] {0, 6, 12, 16}, matcher.find("secret this shit"));
        matcher.clearCache();
        assertArrayEquals(new int[] {0, 6, 12, 16}, matcher.find("secret this shit"));
        matcher.rules = SatrTest.rules("", false);
        assertArrayEquals(new int[] {12, 16}, matcher.find("secret this shit"));
    }

    @Test public void prefixChecksDoNotDependOnTheCacheLength() throws Exception {
        Rules rules = SatrTest.rules("mango*\n", false);
        String tail = "ab".repeat(8192);
        assertEquals(tail, SatrTest.covered(rules, tail));
        assertEquals("#".repeat(5 + tail.length()), SatrTest.covered(rules, "mango" + tail));
    }
}
