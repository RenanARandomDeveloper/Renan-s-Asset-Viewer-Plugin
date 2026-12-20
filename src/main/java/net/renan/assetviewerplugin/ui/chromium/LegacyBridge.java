package net.renan.assetviewerplugin.ui.chromium;

import net.mcreator.ui.chromium.WebView;
import net.renan.assetviewerplugin.util.Log;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefCallback;
import org.cef.handler.*;
import org.cef.misc.BoolRef;
import org.cef.misc.IntRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;

import java.io.IOException;
import java.io.InputStream;

final class LegacyBridge {

    private static final String ORIGIN = "http://mcreator";

    private LegacyBridge() {
    }

    static void attach(WebView view, Scene scene) {
        var resources = new CefResourceRequestHandlerAdapter() {
            @Override
            public CefResourceHandler getResourceHandler(CefBrowser browser, CefFrame frame, CefRequest request) {
                return new Resource(scene, request.getURL().substring(ORIGIN.length()));
            }
        };

        var client = client(view);
        client.removeRequestHandler();
        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override
            public boolean onBeforeBrowse(CefBrowser browser, CefFrame frame, CefRequest request,
                                          boolean userGesture, boolean isRedirect) {
                return !served(request);
            }

            @Override
            public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser, CefFrame frame,
                                                                       CefRequest request, boolean isNavigation,
                                                                       boolean isDownload, String requestInitiator,
                                                                       BoolRef disableDefaultHandling) {
                return served(request) ? resources : null;
            }
        });
    }

    private static boolean served(CefRequest request) {
        return request.getURL().startsWith(ORIGIN + "/");
    }

    private static CefClient client(WebView view) {
        try {
            var field = WebView.class.getDeclaredField("client");
            field.setAccessible(true);
            return (CefClient) field.get(view);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unsupported MCreator WebView", e);
        }
    }

    private static String mime(String path) {
        return switch (path.substring(path.lastIndexOf('.') + 1)) {
            case "html" -> "text/html";
            case "js" -> "text/javascript";
            case "css" -> "text/css";
            case "png" -> "image/png";
            case "json" -> "application/json";
            default -> "application/octet-stream";
        };
    }

    private static final class Resource extends CefResourceHandlerAdapter {

        private final Scene scene;
        private final String path;
        private volatile InputStream stream;
        private volatile boolean cancelled;

        Resource(Scene scene, String path) {
            this.scene = scene;
            this.path = path;
        }

        @Override
        public boolean processRequest(CefRequest request, CefCallback callback) {
            Thread.ofVirtual().name("viewer-request").start(() -> {
                try {
                    stream = scene.handleRequest(path);
                } catch (Exception e) {
                    Log.warn("Error handling request for: {}", path, e);
                }
                if (cancelled)
                    close();
                else
                    callback.Continue();
            });
            return true;
        }

        @Override
        public void getResponseHeaders(CefResponse response, IntRef length, StringRef redirectUrl) {
            boolean found = stream != null;
            response.setMimeType(mime(path));
            response.setStatus(found ? 200 : 404);
            length.set(found ? -1 : 0);
        }

        @Override
        public boolean readResponse(byte[] out, int max, IntRef read, CefCallback callback) {
            var in = stream;
            try {
                int count = in == null ? -1 : in.read(out, 0, max);
                if (count >= 0) {
                    read.set(count);
                    return true;
                }
            } catch (IOException ignored) {
            }
            close();
            return false;
        }

        @Override
        public void cancel() {
            cancelled = true;
            close();
        }

        private void close() {
            var in = stream;
            if (in != null)
                try {
                    in.close();
                } catch (IOException ignored) {
                }
        }
    }
}
