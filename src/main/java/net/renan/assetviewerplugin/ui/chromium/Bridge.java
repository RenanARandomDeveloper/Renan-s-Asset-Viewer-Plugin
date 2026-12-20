package net.renan.assetviewerplugin.ui.chromium;

import net.mcreator.ui.chromium.WebView;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

public final class Bridge {

    private Bridge() {
    }

    public static void attach(WebView view, Scene scene) {
        try {
            var type = Class.forName("net.mcreator.ui.chromium.RequestHandler", false, WebView.class.getClassLoader());
            WebView.class.getMethod("addRequestHandler", type).invoke(view, Proxy.newProxyInstance(
                    type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> dispatch(scene, proxy, method, args)));
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            LegacyBridge.attach(view, scene);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unsupported MCreator WebView", e);
        }
    }

    private static Object dispatch(Scene scene, Object proxy, Method method, Object[] args) throws Throwable {
        if (method.isDefault())
            return InvocationHandler.invokeDefault(proxy, method, args);
        return switch (method.getName()) {
            case "handleRequest" -> scene.handleRequest((String) args[0]);
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> "AssetViewer";
        };
    }
}
