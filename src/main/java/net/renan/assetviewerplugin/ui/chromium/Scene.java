package net.renan.assetviewerplugin.ui.chromium;

import net.mcreator.ui.chromium.RequestHandler;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public interface Scene extends RequestHandler, AutoCloseable {

    default CompletionStage<?> ready() {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    default void close() {
    }
}
