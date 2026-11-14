import java.io.File;
import java.lang.reflect.*;
import java.util.*;
/** Runs the REAL tagging code of an old Music Tag Fixer release (classes from its APK via dex2jar). */
public class OldRun {
    public static void main(String[] a) throws Exception {
        // args: mode(tag|fullscan) file title artist
        String mode = a[0]; File f = new File(a[1]);
        Class<?> ti = Class.forName("ir.musictag.core.TrackInfo");
        Object info = ti.getConstructor().newInstance();
        ti.getMethod("setTitle", String.class).invoke(info, a[2]);
        ti.getMethod("setArtist", String.class).invoke(info, a[3]);
        Class<?> tagger = Class.forName("ir.musictag.core.Tagger");
        Object T = tagger.getField("INSTANCE").get(null);
        if (mode.equals("tag")) {
            Class<?> rec = Class.forName("ir.musictag.core.Recognizer");
            Class<?> cn = Class.forName("ir.musictag.core.CoverNormalizer");
            Object norm = Class.forName("ir.musictag.core.SimpleCoverNormalizer").getField("INSTANCE").get(null);
            rec.getMethod("enrichAndFetchCover", ti, cn, boolean.class).invoke(rec.getField("INSTANCE").get(null), info, norm, true);
            System.out.println("enriched: " + info);
            Class<?> opt = Class.forName("ir.musictag.core.Tagger$Options");
            Object o = opt.getConstructor(boolean.class, boolean.class).newInstance(true, false);
            tagger.getMethod("write", File.class, ti, opt).invoke(T, f, info, o);
        } else {
            Class<?> seg = Class.forName("ir.musictag.core.FullScan$Segment");
            Class<?> res = Class.forName("ir.musictag.core.FullScan$Result");
            List<Object> segs = new ArrayList<>();
            segs.add(seg.getConstructor(double.class, double.class, String.class, String.class, String.class, int.class, double.class)
                .newInstance(0.0, 4.0, "Gloria Gaynor", "I Will Survive", null, 2, 30.0));
            segs.add(seg.getConstructor(double.class, double.class, String.class, String.class, String.class, int.class, double.class)
                .newInstance(4.0, 8.0, "Daft Punk", "One More Time", null, 1, 30.0));
            Object r = res.getConstructor(List.class, int.class, int.class, int.class, Exception.class, double.class).newInstance(segs, 3, 3, 0, null, 8.0);
            tagger.getMethod("writeTracklist", File.class, res, boolean.class).invoke(T, f, r, true);
        }
        System.out.println("written " + f + " " + f.length());
    }
}
