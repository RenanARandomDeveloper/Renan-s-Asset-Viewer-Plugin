package net.renan.assetviewerplugin.ui.chromium;

import net.mcreator.ui.chromium.WebView;

public final class Bridge {

    private static final boolean MODERN = hasRequestHandlers();

    private Bridge() {
    }

    public static void attach(WebView view, Scene scene, String root) {
        if (MODERN)
            Modern.attach(view, scene);
        else
            LegacyBridge.attach(view, scene, root);
    }

    private static boolean hasRequestHandlers() {
        try {
            Class.forName("net.mcreator.ui.chromium.RequestHandler", false, WebView.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException _) {
            return false;
        }
    }

    private static final class Modern {

        static void attach(WebView view, Scene scene) {
            view.addRequestHandler(scene::handleRequest);
        }
    }
}
