package net.renan.assetviewerplugin;

import net.mcreator.plugin.JavaPlugin;
import net.mcreator.plugin.Plugin;
import net.mcreator.plugin.events.workspace.MCreatorLoadedEvent;
import net.mcreator.ui.MCreator;
import net.mcreator.ui.init.L10N;
import net.mcreator.ui.workspace.WorkspacePanel;
import net.mcreator.ui.workspace.resources.WorkspacePanelModels;
import net.mcreator.ui.workspace.resources.WorkspacePanelSounds;
import net.mcreator.ui.workspace.resources.WorkspacePanelStructures;
import net.mcreator.workspace.elements.SoundElement;
import net.mcreator.workspace.resources.Model;
import net.renan.assetviewerplugin.ui.chromium.ModelScene;
import net.renan.assetviewerplugin.ui.chromium.SoundScene;
import net.renan.assetviewerplugin.ui.dialogs.ViewerDialog;
import net.renan.assetviewerplugin.util.Log;

import javax.swing.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

public final class AssetViewer extends JavaPlugin {

    public AssetViewer(Plugin plugin) {
        super(plugin);
        Log.info("Plugin loaded");
        addListener(MCreatorLoadedEvent.class,
                event -> SwingUtilities.invokeLater(() -> hookResourceLists(event.getMCreator())));
    }

    private static void hookResourceLists(MCreator mcreator) {
        if (!(mcreator.getWorkspacePanel() instanceof WorkspacePanel workspacePanel))
            return;

        Stream.of(WorkspacePanelModels.class, WorkspacePanelStructures.class, WorkspacePanelSounds.class)
                .<JPanel>map(workspacePanel.resourcesPan::getResourcePanel)
                .filter(Objects::nonNull)
                .flatMap(panel -> Arrays.stream(panel.getComponents()))
                .forEach(child -> {
                    if (child instanceof JScrollPane scroll && scroll.getViewport().getView() instanceof JList<?> list)
                        onRightClick(list, element -> open(mcreator, element));
                });
    }

    private static void onRightClick(JList<?> list, Consumer<Object> action) {
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (SwingUtilities.isRightMouseButton(e) && index >= 0
                        && list.getCellBounds(index, index).contains(e.getPoint()))
                    action.accept(list.getModel().getElementAt(index));
            }
        });
    }

    private static void open(MCreator mcreator, Object element) {
        var name = element instanceof Model model ? model.getReadableName() : element.toString();
        try {
            var dialog = switch (element) {
                case Model model -> new ViewerDialog(mcreator,
                        L10N.t("plugin.assetviewer.model.title", name, model.getType().name()), "index.html", 65, 70,
                        (owner, root) -> new ModelScene(owner, mcreator.getWorkspace(), model, root));
                case SoundElement sound -> new ViewerDialog(mcreator, L10N.t("plugin.assetviewer.sound.title", name),
                        "sounds.html", 35, 50, (ignored, root) -> new SoundScene(mcreator.getWorkspace(), sound, root));
                case String structure -> {
                    var file = new File(mcreator.getFolderManager().getStructuresDir(), structure + ".nbt").toPath();
                    yield !Files.isRegularFile(file) ? null : new ViewerDialog(mcreator,
                            L10N.t("plugin.assetviewer.model.title", name, "NBT"), "index.html", 65, 70,
                            (owner, root) -> new ModelScene(owner, mcreator.getWorkspace(), file, root));
                }
                default -> null;
            };
            if (dialog == null)
                return;

            dialog.setVisible(true);
            dialog.ready().whenComplete((ignored, error) -> {
                if (error != null)
                    SwingUtilities.invokeLater(() -> {
                        dialog.dispose();
                        fail(mcreator, name, error);
                    });
            });
        } catch (Exception e) {
            fail(mcreator, name, e);
        }
    }

    private static void fail(MCreator mcreator, String name, Throwable error) {
        Log.error("Failed to display {}", name, error);
        JOptionPane.showMessageDialog(mcreator,
                L10N.t("plugin.assetviewer.model.error.display", name) + "\n" + Objects.requireNonNullElse(error.getMessage(),
                        error.toString()), L10N.t("plugin.assetviewer.name"), JOptionPane.ERROR_MESSAGE);
    }
}
