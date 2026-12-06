package com.eclipse.mcp.server.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.manipulation.OrganizeImportsOperation;
import org.eclipse.jdt.core.manipulation.OrganizeImportsOperation.IChooseImportQuery;
import org.eclipse.jdt.core.search.TypeNameMatch;
import org.eclipse.ui.PlatformUI;

/**
 * Organizes imports in Java source files using Eclipse's import organizer with project-specific settings.
 *
 * <p>Accepts an absolute filesystem path to a {@code .java} file, or to a directory together
 * with {@code recursive: true}. A simple name that several types on the classpath share gets no
 * import; the result lists it with its candidates, so the caller writes that import itself.</p>
 */
public class OrganizeImportsTool implements Tool {

	@Override
	public Object execute(Map<String, Object> arguments) throws Exception {
		String path = (String) arguments.get("path");
		if (path == null || path.isBlank()) {
			throw new IllegalArgumentException("Required parameter 'path' is missing");
		}
		return PlatformUI.getWorkbench().getDisplay().syncCall(() -> {
			try {
				return organizePath(path, Boolean.TRUE.equals(arguments.get("recursive")));
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
	}

	/**
	 * Organizes imports for all Java files at the given path.
	 */
	private Map<String, Object> organizePath(String path, boolean recursive) throws Exception {
		String normalizedPath = Path.of(path).normalize().toString();
		IProject project = resolveProject(normalizedPath);
		if (!project.isOpen()) {
			throw new IllegalStateException("Project '" + project.getName() + "' is not open");
		}

		String projectPath = project.getLocation().toOSString();
		String relativePath = normalizedPath.substring(projectPath.length());
		IResource resource = relativePath.isEmpty()
				? project
				: project.findMember(relativePath);

		if (resource == null) {
			throw new IllegalArgumentException("Resource not found in project: " + path);
		}

		if (resource instanceof IContainer && !recursive) {
			throw new IllegalArgumentException("'" + path
					+ "' is a directory; pass recursive: true to organize the imports of every Java file below it");
		}

		List<ICompilationUnit> units = collectCompilationUnits(resource);
		List<String> organizedFiles = new ArrayList<>();
		Map<String, Map<String, List<String>>> ambiguous = new LinkedHashMap<>();

		for (ICompilationUnit cu : units) {
			// a file written outside Eclipse: without this the stale copy would be organized
			cu.getResource().refreshLocal(IResource.DEPTH_ZERO, new NullProgressMonitor());
			Map<String, List<String>> ambiguousNames = organizeCompilationUnit(cu);
			organizedFiles.add(cu.getElementName());
			if (!ambiguousNames.isEmpty()) {
				ambiguous.put(cu.getElementName(), ambiguousNames);
			}
		}

		Map<String, Object> result = new HashMap<>();
		result.put("status", "organized");
		result.put("fileCount", organizedFiles.size());
		result.put("files", organizedFiles);
		if (!ambiguous.isEmpty()) {
			result.put("ambiguous", ambiguous);
		}
		return result;
	}

	/**
	 * Organizes imports in a single compilation unit.
	 *
	 * @return the simple names that got no import because several types share them, each with
	 *         the fully qualified candidates
	 */
	private Map<String, List<String>> organizeCompilationUnit(ICompilationUnit cu) throws Exception {
		Map<String, List<String>> ambiguous = new LinkedHashMap<>();
		IChooseImportQuery reportChoices = (openChoices, ranges) -> {
			for (TypeNameMatch[] choices : openChoices) {
				ambiguous.put(choices[0].getSimpleTypeName(),
						Arrays.stream(choices).map(TypeNameMatch::getFullyQualifiedName).toList());
			}
			return new TypeNameMatch[0];
		};
		OrganizeImportsOperation op = new OrganizeImportsOperation(
				cu,
				null,  // no pre-parsed AST — let it parse fresh
				true,  // ignoreLowerCaseNames
				true,  // save after organizing
				true,  // allowSyntaxErrors
				reportChoices);
		op.run(new NullProgressMonitor());
		return ambiguous;
	}

	/**
	 * Collects all {@link ICompilationUnit}s from the given resource.
	 */
	private List<ICompilationUnit> collectCompilationUnits(IResource resource) throws Exception {
		List<ICompilationUnit> units = new ArrayList<>();

		if (resource instanceof IFile file && file.getName().endsWith(".java")) {
			ICompilationUnit cu = JavaCore.createCompilationUnitFrom(file);
			if (cu != null) {
				units.add(cu);
			}
		} else if (resource instanceof IContainer container) {
			collectFromContainer(container, units);
		}

		return units;
	}

	/**
	 * Recursively collects compilation units from a container (project or folder).
	 */
	private void collectFromContainer(IContainer container, List<ICompilationUnit> units) throws Exception {
		for (IResource member : container.members()) {
			if (member instanceof IFile file && file.getName().endsWith(".java")) {
				ICompilationUnit cu = JavaCore.createCompilationUnitFrom(file);
				if (cu != null) {
					units.add(cu);
				}
			} else if (member instanceof IContainer subContainer) {
				collectFromContainer(subContainer, units);
			}
		}
	}

	/**
	 * Resolves an absolute filesystem path to the deepest enclosing Eclipse project.
	 */
	private IProject resolveProject(String normalizedPath) {
		IProject bestMatch = null;
		int bestMatchLength = -1;

		for (IProject project : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
			IPath location = project.getLocation();
			if (location == null) {
				continue;
			}
			String projectPath = location.toOSString();
			if (normalizedPath.equals(projectPath) || normalizedPath.startsWith(projectPath + "/")) {
				if (projectPath.length() > bestMatchLength) {
					bestMatch = project;
					bestMatchLength = projectPath.length();
				}
			}
		}

		if (bestMatch == null) {
			throw new IllegalArgumentException("No Eclipse project found for path: " + normalizedPath);
		}
		return bestMatch;
	}
}
