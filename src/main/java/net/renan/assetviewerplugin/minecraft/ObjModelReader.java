package net.renan.assetviewerplugin.minecraft;

import de.javagl.obj.*;
import net.renan.assetviewerplugin.util.math.Vec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class ObjModelReader {

    private static final double[][] DEFAULT_UV = {{0, 0}, {0, 1}, {1, 1}, {1, 0}};

    public static void read(Path objFile, Path mtlFile, Mesh mesh) throws IOException {
        var materials = new HashMap<String, Mtl>();
        if (mtlFile != null && Files.isRegularFile(mtlFile)) {
            try (var in = Files.newInputStream(mtlFile)) {
                MtlReader.read(in).forEach(mtl -> materials.put(mtl.getName(), mtl));
            }
        }
        try (var in = Files.newInputStream(objFile)) {
            var obj = ObjReader.read(in);
            if (obj.getNumMaterialGroups() == 0) {
                for (int f = 0; f < obj.getNumFaces(); f++)
                    face(obj, obj.getFace(f), "", materials, mesh);
            }
            for (int g = 0; g < obj.getNumMaterialGroups(); g++) {
                var group = obj.getMaterialGroup(g);
                for (int f = 0; f < group.getNumFaces(); f++)
                    face(obj, group.getFace(f), group.getName(), materials, mesh);
            }
        }
    }

    private static void face(Obj obj, ObjFace face, String name, Map<String, Mtl> materials, Mesh mesh) {
        int count = Math.min(face.getNumVertices(), 4);
        if (count < 3)
            return;

        var points = new Vec[count];
        var uv = new double[count][];
        for (int i = 0; i < count; i++) {
            points[i] = vec(obj.getVertex(face.getVertexIndex(i)));
            if (face.containsTexCoordIndices()) {
                var t = obj.getTexCoord(face.getTexCoordIndex(i));
                uv[i] = new double[]{t.getX(), t.getY()};
            } else {
                uv[i] = DEFAULT_UV[i];
            }
        }

        var mtl = materials.get(name);
        var kd = mtl == null || mtl.getKd() == null ? Vec.ONE : vec(mtl.getKd());
        var ka = mtl == null || mtl.getKa() == null ? Vec.ZERO : vec(mtl.getKa());
        double light = 1;
        if ((int) ((ka.x() + ka.y() + ka.z()) * 5) == 0) {
            light = face.containsNormalIndices() ? shade(vec(obj.getNormal(face.getNormalIndex(0)))) : Mesh.shade(points);
        }
        mesh.polygon(name, points, uv, kd.scale(light));
    }

    private static double shade(Vec normal) {
        var a = Math.abs(normal.x()) < Math.abs(normal.y()) ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
        var u = a.cross(normal);
        return Mesh.shade(new Vec[]{Vec.ZERO, u, normal.cross(u)});
    }

    private static Vec vec(FloatTuple t) {
        return new Vec(t.getX(), t.getY(), t.getZ());
    }
}
