package com.radarmmitra.radarmmitra;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import kotlin.Pair;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RadarTest {

    private List<View> all(View v) {
        List<View> out = new ArrayList<>();
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) out.addAll(all(g.getChildAt(i)));
        }
        return out;
    }

    private String texts(MainActivity a) {
        StringBuilder sb = new StringBuilder();
        for (View v : all(a.getWindow().getDecorView()))
            if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        return sb.toString();
    }

    private void shot(MainActivity a, String name) throws Exception {
        View root = a.getWindow().getDecorView();
        int w = 1080, h = 2200;
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        File out = new File("/home/hatch/workspace/radarmmitra-app/qa/" + name);
        out.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(out)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
        System.out.println("SHOT " + name + " " + out.length());
        assertTrue(out.length() > 5000);
    }

    @Test
    public void mathDistanceAndBearing() {
        // -48 dBm wifi 5GHz: tx -45, n 2.7 -> ~1.3 m
        double d = RadarMath.INSTANCE.distance("wifi", 5180, -48, null);
        assertTrue("dist " + d, d > 0.8 && d < 2.0);
        // weaker signal = farther
        assertTrue(RadarMath.INSTANCE.distance("wifi", 2437, -80, null)
                > RadarMath.INSTANCE.distance("wifi", 2437, -50, null));
        // BLE tx power honoured
        assertTrue(RadarMath.INSTANCE.distance("ble", 2400, -59, -59) > 0.9);
        assertEquals(6, RadarMath.INSTANCE.freqToChannel(2437));
        assertEquals(36, RadarMath.INSTANCE.freqToChannel(5180));
        // bearing: samples peaking at 90 deg
        List<double[]> samples = new ArrayList<>();
        for (int h = 0; h < 360; h += 15) {
            double fall = RadarMath.INSTANCE.angDiff(h, 90);
            samples.add(new double[]{h, -50 - fall / 6.0});
        }
        Pair<Double, Double> b = RadarMath.INSTANCE.bearing(samples);
        assertNotNull(b.getFirst());
        assertTrue("bearing " + b.getFirst(), RadarMath.INSTANCE.angDiff(b.getFirst(), 90) < 15);
        assertTrue(b.getSecond() > 0.3);
        // flat samples -> no direction
        List<double[]> flat = new ArrayList<>();
        for (int h = 0; h < 360; h += 30) flat.add(new double[]{h, -60});
        assertNull(RadarMath.INSTANCE.bearing(flat).getFirst());
        assertEquals("1.3 m", RadarMath.INSTANCE.distLabel(1.26));
        assertTrue(RadarMath.INSTANCE.dirLabel(90.0).startsWith("E"));
    }

    @Test
    public void demoUiRendersAndScreenshots() throws Exception {
        Intent intent = new Intent();
        intent.putExtra("demo", true);
        MainActivity a = Robolectric.buildActivity(MainActivity.class, intent).setup().get();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS);
        String t = texts(a);
        assertTrue(t.contains("RadarMitra"));
        assertTrue(t.contains("HomeWiFi-5G"));
        assertTrue(t.contains("Galaxy Buds"));
        assertTrue(t.contains("Wi-Fi 3"));
        assertTrue(t.contains("Bluetooth 2"));
        assertTrue(t.contains("Confidence"));
        assertTrue(t.contains("Direction unavailable"));
        assertTrue(t.contains("% signal"));
        assertTrue(t.contains("dBm"));
        assertTrue(t.contains("Track"));
        assertTrue(t.contains("Devices detected"));
        shot(a, "native-radar-v141.png");

        // tap first device card -> hunt detail dialog
        View card = null;
        for (View v : all(a.getWindow().getDecorView())) {
            if (v instanceof TextView && "HomeWiFi-5G".equals(((TextView) v).getText().toString())) {
                card = (View) v.getParent().getParent().getParent();
                break;
            }
        }
        assertNotNull(card);
        card.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        shot(a, "native-radar-v141-detail.png");
    }

    @Test
    public void plainLaunchNoCrash() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        assertTrue(texts(a).contains("RadarMitra"));
    }
}
