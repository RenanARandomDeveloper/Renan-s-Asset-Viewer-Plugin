package net.renan.assetviewerplugin.ui.chromium;

import java.io.InputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public interface Scene extends AutoCloseable {

    InputStream handleRequest(String path) throws Exception;

    default CompletionStage<?> ready() {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    default void close() {
    }
}