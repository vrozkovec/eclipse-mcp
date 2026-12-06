package com.eclipse.mcp.server.tools;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;

/**
 * Refreshes projects in the workspace, equivalent to pressing F5, then builds what changed and
 * reports the errors. When the call returns, the class files match the sources on disk.
 *
 * <p>If {@code projectName} is provided, only that project is refreshed and its errors are
 * listed. Otherwise all open projects are refreshed and only the error count is returned.</p>
 */
public class RefreshWorkspaceTool implements Tool {

    @Override
    public Object execute(Map<String, Object> arguments) throws Exception {
        String projectName = (String) arguments.get("projectName");

        List<IProject> projects = new ArrayList<>();
        if (projectName != null && !projectName.isBlank()) {
            IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
            if (!project.exists() || !project.isOpen()) {
                throw new IllegalArgumentException("Project not found or not open: " + projectName);
            }
            projects.add(project);
        } else {
            for (IProject project : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
                if (project.isOpen()) {
                    projects.add(project);
                }
            }
        }

        for (IProject project : projects) {
            project.refreshLocal(IResource.DEPTH_INFINITE, new NullProgressMonitor());
        }
        build();

        List<Map<String, Object>> errors = new ArrayList<>();
        for (IProject project : projects) {
            errors.addAll(GetProblemsTool.errorsOf(project));
        }

        Map<String, Object> result = new HashMap<>();
        result.put("status", "refreshed");
        result.put("projectCount", projects.size());
        result.put("projects", projects.stream().map(IProject::getName).toList());
        result.put("errorCount", errors.size());
        if (projects.size() == 1) {
            result.put("errors", errors);
        }
        return result;
    }

    /**
     * Builds every pending change of the workspace and returns when the build is done. Waiting
     * for the auto-build job instead would race it: that job starts with a delay, so "no build
     * job" right after a refresh proves nothing.
     *
     * @throws CoreException if the build fails as a whole (compile errors only leave markers)
     */
    static void build() throws CoreException {
        ResourcesPlugin.getWorkspace().build(IncrementalProjectBuilder.INCREMENTAL_BUILD, new NullProgressMonitor());
    }
}
