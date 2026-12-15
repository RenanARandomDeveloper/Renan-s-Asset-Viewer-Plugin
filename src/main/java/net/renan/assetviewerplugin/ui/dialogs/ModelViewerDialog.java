package net.renan.assetviewerplugin.ui.dialogs;

import module java.desktop;
import net.mcreator.ui.MCreator;
import net.mcreator.ui.chromium.WebView;
import net.mcreator.ui.dialogs.MCreatorDialog;
import net.mcreator.ui.init.L10N;
import net.mcreator.workspace.resources.Model;
import net.renan.assetviewerplugin.ui.chromium.ModelScene;

import java.io.IOException;

public final class ModelViewerDialog extends MCreatorDialog {

    public ModelViewerDialog(MCreator mcreator, Model model) throws IOException {
        super(mcreator, L10N.t("plugin.assetviewer.model.title", model.getReadableName(), model.getType().name()));

        var root = "/assetviewer/" + System.nanoTime() + "/";
        var scene = new ModelScene(this, mcreator.getWorkspace(), model, root);
        var view = new WebView("http://mcreator" + root + "index.html");
        view.addRequestHandler(scene);
        setContentPane(view);

        var screen = mcreator.getGraphicsConfiguration().getBounds();
        setSize(screen.width * 65 / 100, screen.height * 70 / 100);
        setLocationRelativeTo(mcreator);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                view.close();
            }
        });
    }
}
