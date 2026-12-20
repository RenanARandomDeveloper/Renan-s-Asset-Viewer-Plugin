package net.renan.assetviewerplugin.ui.dialogs;

import net.mcreator.ui.MCreator;
import net.mcreator.ui.chromium.WebView;
import net.mcreator.ui.dialogs.MCreatorDialog;
import net.renan.assetviewerplugin.ui.chromium.Bridge;
import net.renan.assetviewerplugin.ui.chromium.Scene;

import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.concurrent.CompletionStage;

public final class ViewerDialog extends MCreatorDialog {

    private final Scene scene;

    public ViewerDialog(MCreator mcreator, String title, String page, int width, int height, Content content)
            throws IOException {
        super(mcreator, title);

        var root = "/assetviewer/" + System.nanoTime() + "/";
        scene = content.create(this, root);
        var view = new WebView("http://mcreator" + root + page);
        Bridge.attach(view, scene);
        setContentPane(view);

        var screen = mcreator.getGraphicsConfiguration().getBounds();
        setSize(screen.width * width / 100, screen.height * height / 100);
        setLocationRelativeTo(mcreator);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                view.close();
                scene.close();
            }
        });
    }

    public CompletionStage<?> ready() {
        return scene.ready();
    }

    public interface Content {
        Scene create(Window owner, String root) throws IOException;
    }
}