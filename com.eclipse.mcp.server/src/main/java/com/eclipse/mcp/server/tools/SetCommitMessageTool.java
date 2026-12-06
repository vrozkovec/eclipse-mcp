package com.eclipse.mcp.server.tools;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.core.runtime.Path;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.egit.core.RepositoryCache;
import org.eclipse.egit.ui.internal.dialogs.SpellcheckableMessageArea;
import org.eclipse.egit.ui.internal.staging.StagingView;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PlatformUI;

/**
 * Puts a prepared commit message into the Git Staging view of one repository, for the developer
 * to review, stage and commit. It stages nothing and commits nothing.
 *
 * <p>Text the developer typed is never replaced: the field must be empty, or still hold exactly
 * what this tool put there.</p>
 *
 * <p>The staging view is internal to EGit and offers no way to read its message field, so the
 * field is read by reflection. After an EGit change the tool fails with an error; it never
 * writes without having read.</p>
 */
public class SetCommitMessageTool implements Tool {

    private static final int RELOAD_TIMEOUT_MILLIS = 15_000;

    /** The message this tool last put into the field of each repository, by its git directory. */
    private static final Map<File, String> SET_BY_TOOL = new ConcurrentHashMap<>();

    @Override
    public Object execute(Map<String, Object> arguments) throws Exception {
        if (!(arguments.get("path") instanceof String path) || path.isBlank()) {
            throw new IllegalArgumentException("path is required");
        }
        if (!(arguments.get("message") instanceof String message) || message.isBlank()) {
            throw new IllegalArgumentException("message is required");
        }
        Repository repository = repositoryOf(path.strip());

        Display display = PlatformUI.getWorkbench().getDisplay();
        StagingView view = display.syncCall(() -> {
            IWorkbenchWindow window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
            if (window == null) {
                window = PlatformUI.getWorkbench().getWorkbenchWindows()[0];
            }
            StagingView staging = (StagingView) window.getActivePage().showView(StagingView.VIEW_ID, null,
                    IWorkbenchPage.VIEW_VISIBLE);
            if (staging.getCurrentRepository() != repository) {
                staging.reload(repository);
            }
            return staging;
        });
        // the view switches repositories in a UI job, which also restores the message it saved
        // for that repository: reading or writing before it ends would hit the wrong text
        long deadline = System.currentTimeMillis() + RELOAD_TIMEOUT_MILLIS;
        do {
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("The Git Staging view is still loading; nothing was written");
            }
            Thread.sleep(200);
        } while (Arrays.stream(Job.getJobManager().find(null))
                .anyMatch(job -> job.getClass().getName().startsWith(StagingView.class.getName())));

        String own = SET_BY_TOOL.get(repository.getDirectory());
        String kept = display.syncCall(() -> {
            if (view.getCurrentRepository() != repository) {
                throw new IllegalStateException("The Git Staging view shows another repository; nothing was written");
            }
            Field field = StagingView.class.getDeclaredField("commitMessageText");
            field.setAccessible(true);
            String existing = ((SpellcheckableMessageArea) field.get(view)).getText();
            if (!existing.isBlank() && (own == null || !normalized(existing).equals(normalized(own)))) {
                return existing;
            }
            view.setCommitText(message);
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("repository", repository.getWorkTree().getAbsolutePath());
        if (kept != null) {
            result.put("status", "kept");
            result.put("reason", "The commit message field already holds text that this tool did not write; it was left as it is.");
            result.put("existingMessage", kept);
        } else {
            SET_BY_TOOL.put(repository.getDirectory(), message);
            result.put("status", "set");
        }
        return result;
    }

    /**
     * Finds the repository whose working tree holds the path: the nearest {@code .git} directory
     * above it, so a repository nested in another one's tree is not mistaken for the outer one.
     */
    private static Repository repositoryOf(String path) throws Exception {
        for (File directory = new File(path); directory != null; directory = directory.getParentFile()) {
            File gitDirectory = new File(directory, ".git");
            if (gitDirectory.isDirectory()) {
                return RepositoryCache.INSTANCE.lookupRepository(gitDirectory);
            }
        }
        // a linked worktree has a .git file; Eclipse knows such a repository only once it is added
        Repository repository = RepositoryCache.INSTANCE.getRepository(Path.fromOSString(path));
        if (repository == null) {
            throw new IllegalArgumentException("No git repository contains " + path);
        }
        return repository;
    }

    private static String normalized(String text) {
        return text.replace("\r\n", "\n").strip();
    }
}
