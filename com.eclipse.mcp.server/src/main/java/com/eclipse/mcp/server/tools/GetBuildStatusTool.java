package com.eclipse.mcp.server.tools;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.SWT;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.PlatformUI;

/**
 * Reports the current build status of the workspace.
 *
 * <p>Returns whether auto-build or manual build jobs are currently running,
 * whether auto-build is enabled, error/warning counts, the running jobs and the state of
 * the UI thread. It never waits for the UI thread itself, so it answers while Eclipse shows
 * a modal dialog or another call is stuck.</p>
 */
public class GetBuildStatusTool implements Tool {

    @Override
    public Object execute(Map<String, Object> arguments) throws Exception {
        return getBuildStatus();
    }

    private Map<String, Object> getBuildStatus() throws Exception {
        var workspace = ResourcesPlugin.getWorkspace();
        var jobManager = Job.getJobManager();

        Job[] autoBuilds = jobManager.find(ResourcesPlugin.FAMILY_AUTO_BUILD);
        Job[] manualBuilds = jobManager.find(ResourcesPlugin.FAMILY_MANUAL_BUILD);

        boolean autoBuildRunning = autoBuilds.length > 0;
        boolean manualBuildRunning = manualBuilds.length > 0;
        boolean building = autoBuildRunning || manualBuildRunning;

        // Count errors and warnings across all open projects
        int errorCount = 0;
        int warningCount = 0;
        for (var project : workspace.getRoot().getProjects()) {
            if (project.isOpen()) {
                var markers = project.findMarkers(
                        org.eclipse.core.resources.IMarker.PROBLEM, true,
                        org.eclipse.core.resources.IResource.DEPTH_INFINITE);
                for (var marker : markers) {
                    int severity = marker.getAttribute(
                            org.eclipse.core.resources.IMarker.SEVERITY, -1);
                    if (severity == org.eclipse.core.resources.IMarker.SEVERITY_ERROR) {
                        errorCount++;
                    } else if (severity == org.eclipse.core.resources.IMarker.SEVERITY_WARNING) {
                        warningCount++;
                    }
                }
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("building", building);
        result.put("autoBuildRunning", autoBuildRunning);
        result.put("manualBuildRunning", manualBuildRunning);
        result.put("autoBuildEnabled", workspace.isAutoBuilding());
        result.put("errors", errorCount);
        result.put("warnings", warningCount);
        result.put("ui", uiState());
        result.put("runningJobs", Arrays.stream(jobManager.find(null))
                .filter(job -> job.getState() == Job.RUNNING && !job.isSystem())
                .map(Job::getName)
                .toList());
        return result;
    }

    /**
     * Says whether Eclipse's UI thread answers, and what keeps it busy when it does not: a
     * call that needs the UI thread (formatting, refactoring, a launch prompt) waits for it.
     *
     * @return {@code responsive}, the title of an open modal dialog if there is one, and the
     *         UI thread's top stack frames when it did not answer within two seconds
     */
    private static Map<String, Object> uiState() throws InterruptedException, ExecutionException {
        Display display = PlatformUI.getWorkbench().getDisplay();
        CompletableFuture<String> modalDialog = new CompletableFuture<>();
        display.asyncExec(() -> modalDialog.complete(Arrays.stream(display.getShells())
                .filter(shell -> shell.isVisible()
                        && (shell.getStyle() & (SWT.APPLICATION_MODAL | SWT.SYSTEM_MODAL | SWT.PRIMARY_MODAL)) != 0)
                .map(Shell::getText)
                .findFirst()
                .orElse("")));

        Map<String, Object> ui = new LinkedHashMap<>();
        try {
            String title = modalDialog.get(2, TimeUnit.SECONDS);
            ui.put("responsive", true);
            if (!title.isEmpty()) {
                ui.put("modalDialog", title);
            }
        } catch (TimeoutException e) {
            ui.put("responsive", false);
            ui.put("uiThread", Arrays.stream(display.getThread().getStackTrace())
                    .limit(15)
                    .map(StackTraceElement::toString)
                    .toList());
        }
        return ui;
    }
}
