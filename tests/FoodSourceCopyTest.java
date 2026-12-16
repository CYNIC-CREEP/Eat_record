package com.eatrecord.app;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

public final class FoodSourceCopyTest {
    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("eat-record-original-");
        Path output = folder.resolve("original.jpg");
        Path partial = folder.resolve("original.jpg.partial");
        try {
            byte[] sample = args.length == 0 ? new byte[180000] : Files.readAllBytes(Paths.get(args[0]));
            if (args.length == 0) for (int index = 0; index < sample.length; index++) sample[index] = (byte) index;
            FoodSourceCopy.copy(new ByteArrayInputStream(sample), output.toFile(), sample.length);
            if (!Arrays.equals(sample, Files.readAllBytes(output)) || Files.exists(partial)) {
                throw new AssertionError("Published original is not an exact stream copy");
            }
            expectFailure(() -> FoodSourceCopy.copy(new ByteArrayInputStream(new byte[]{6}), output.toFile(), 10));
            if (!Arrays.equals(sample, Files.readAllBytes(output))) throw new AssertionError("Existing original was replaced");
            Files.delete(output);
            expectFailure(() -> FoodSourceCopy.copy(new ByteArrayInputStream(sample), output.toFile(), sample.length - 1));
            if (Files.exists(output) || Files.exists(partial)) throw new AssertionError("Oversize copy published partial data");
            expectFailure(() -> FoodSourceCopy.copy(new InputStream() {
                @Override public int read() throws IOException { throw new IOException("Simulated provider interruption"); }
            }, output.toFile(), 1000));
            if (Files.exists(output) || Files.exists(partial)) throw new AssertionError("Interrupted copy leaked data");
            System.out.println("PASS: exact source copy, collision protection, size bound, and interruption cleanup"
                    + (args.length > 0 ? " with provided JPEG" : ""));
        } finally {
            Files.deleteIfExists(partial);
            Files.deleteIfExists(output);
            Files.deleteIfExists(folder);
        }
    }

    private static void expectFailure(IoAction action) throws Exception {
        try { action.run(); }
        catch (IOException expected) { return; }
        throw new AssertionError("Expected source-copy failure");
    }

    private interface IoAction { void run() throws Exception; }
}
