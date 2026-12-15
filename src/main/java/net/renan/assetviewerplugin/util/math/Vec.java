package net.renan.assetviewerplugin.util.math;

import com.google.gson.JsonElement;

import static java.lang.Math.cos;
import static java.lang.Math.sin;

public record Vec(double x, double y, double z) {

    public static final Vec ZERO = new Vec(0, 0, 0);
    public static final Vec ONE = new Vec(1, 1, 1);

    public static Vec of(JsonElement json) {
        if (json == null)
            return ZERO;
        var a = json.getAsJsonArray();
        return new Vec(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    public double[] array() {
        return new double[]{x, y, z};
    }

    public Vec add(Vec o) {
        return new Vec(x + o.x, y + o.y, z + o.z);
    }

    public Vec sub(Vec o) {
        return new Vec(x - o.x, y - o.y, z - o.z);
    }

    public Vec mul(Vec o) {
        return new Vec(x * o.x, y * o.y, z * o.z);
    }

    public Vec scale(double s) {
        return new Vec(x * s, y * s, z * s);
    }

    public Vec cross(Vec o) {
        return new Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
    }

    public Vec rotate(Vec r) {
        double y1 = y * cos(r.x) - z * sin(r.x), z1 = y * sin(r.x) + z * cos(r.x);
        double x2 = x * cos(r.y) + z1 * sin(r.y), z2 = z1 * cos(r.y) - x * sin(r.y);
        return new Vec(x2 * cos(r.z) - y1 * sin(r.z), x2 * sin(r.z) + y1 * cos(r.z), z2);
    }

    public Vec corner(Vec max, int bits) {
        return new Vec((bits & 4) != 0 ? max.x : x, (bits & 2) != 0 ? max.y : y, (bits & 1) != 0 ? max.z : z);
    }
}
