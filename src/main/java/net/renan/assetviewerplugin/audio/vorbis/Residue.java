package net.renan.assetviewerplugin.audio.vorbis;

import java.io.IOException;

final class Residue {
    final int type;
    private final int begin, end, partition, classes, classbook;
    private final int[][] books;
    private final Codebook[] codebooks;

    Residue(Bits in, Codebook[] codebooks) throws IOException {
        this.codebooks = codebooks;
        type = in.read(16);
        if (type > 2)
            throw new IOException("Invalid Vorbis residue type");
        begin = in.read(24);
        end = in.read(24);
        partition = in.read(24) + 1;
        classes = in.read(6) + 1;
        classbook = in.read(8);
        if (classbook >= codebooks.length)
            throw new IOException("Invalid Vorbis residue");
        var cascade = new int[classes];
        for (int i = 0; i < classes; i++) {
            int low = in.read(3);
            cascade[i] = (in.read(1) != 0 ? in.read(5) << 3 : 0) | low;
        }
        books = new int[classes][8];
        for (int i = 0; i < classes; i++)
            for (int j = 0; j < 8; j++) {
                books[i][j] = (cascade[i] & 1 << j) != 0 ? in.read(8) : -1;
                if (books[i][j] >= codebooks.length
                        || books[i][j] >= 0 && codebooks[books[i][j]].table == null)
                    throw new IOException("Invalid Vorbis residue");
            }
    }

    void decode(Bits in, float[][] vectors, boolean[] skip) {
        int size = vectors[0].length, from = Math.min(begin, size), to = Math.min(end, size);
        int count = (to - from) / partition;
        var classbook = codebooks[this.classbook];
        int perWord = classbook.dimensions;
        var assigned = new int[vectors.length][count + perWord];
        for (int pass = 0; pass < 8; pass++)
            for (int p = 0; p < count; ) {
                if (pass == 0)
                    for (int j = 0; j < vectors.length; j++)
                        if (!skip[j]) {
                            int word = classbook.scalar(in);
                            for (int i = perWord - 1; i >= 0; i--) {
                                assigned[j][p + i] = word % classes;
                                word /= classes;
                            }
                        }
                for (int i = 0; i < perWord && p < count; i++, p++)
                    for (int j = 0; j < vectors.length; j++) {
                        int book = skip[j] ? -1 : books[assigned[j][p]][pass];
                        if (book >= 0)
                            add(in, codebooks[book], vectors[j], from + p * partition);
                    }
                if (in.overrun)
                    return;
            }
    }

    private void add(Bits in, Codebook book, float[] out, int offset) {
        int dim = book.dimensions;
        if (type == 0) {
            int stride = partition / dim;
            for (int i = 0; i < stride; i++) {
                int entry = book.scalar(in) * dim;
                for (int j = 0; j < dim; j++)
                    out[offset + i + j * stride] += book.table[entry + j];
            }
        } else
            for (int i = 0; i < partition; i += dim) {
                int entry = book.scalar(in) * dim;
                for (int j = 0; j < dim; j++)
                    out[offset + i + j] += book.table[entry + j];
            }
    }
}
