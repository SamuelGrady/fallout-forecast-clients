package dev.falloutforecast.mc.test;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Tiny assertion helper (no test framework is available offline). */
public final class T {
    private T() {}

    static int checks, failures;

    public static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            if (failures <= 25) System.out.println("  FAIL: " + what);
        }
    }

    public static void eq(Object actual, Object expected, String what) {
        boolean ok = Objects.equals(actual, expected);
        if (!ok && actual instanceof Number a && expected instanceof Number e) ok = a.doubleValue() == e.doubleValue();
        check(ok, what + " — expected " + expected + " got " + actual);
    }

    public static void near(double actual, double expected, double tol, String what) {
        check(Math.abs(actual - expected) <= tol, what + " — expected " + expected + " got " + actual);
    }

    /** Structural JSON equality; numbers compare with f32-level tolerance. */
    public static void jsonEq(Object a, Object b, String what) {
        String diff = diff(a, b, "$");
        check(diff == null, what + (diff == null ? "" : " — " + diff));
    }

    static String diff(Object a, Object b, String path) {
        if (a instanceof Number x && b instanceof Number y) {
            double dx = x.doubleValue(), dy = y.doubleValue();
            double tol = Math.max(1e-6, Math.abs(dy) * 1e-6);
            return Math.abs(dx - dy) <= tol ? null : path + ": " + dx + " != " + dy;
        }
        if (a instanceof Map<?, ?> ma && b instanceof Map<?, ?> mb) {
            if (!ma.keySet().equals(mb.keySet())) return path + ": keys " + ma.keySet() + " != " + mb.keySet();
            for (Object k : ma.keySet()) {
                String d = diff(ma.get(k), mb.get(k), path + "." + k);
                if (d != null) return d;
            }
            return null;
        }
        if (a instanceof List<?> la && b instanceof List<?> lb) {
            if (la.size() != lb.size()) return path + ": size " + la.size() + " != " + lb.size();
            for (int i = 0; i < la.size(); i++) {
                String d = diff(la.get(i), lb.get(i), path + "[" + i + "]");
                if (d != null) return d;
            }
            return null;
        }
        return Objects.equals(a, b) ? null : path + ": " + a + " != " + b;
    }

    public static void done(String suite) {
        System.out.println(suite + ": " + (checks - failures) + "/" + checks + " checks passed");
        if (failures > 0) {
            System.exit(1);
        }
    }
}
