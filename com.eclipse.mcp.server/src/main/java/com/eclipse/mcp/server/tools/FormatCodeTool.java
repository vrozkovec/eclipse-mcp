package com.eclipse.mcp.server.tools;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.ToolFactory;
import org.eclipse.jdt.core.formatter.CodeFormatter;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.Region;
import org.eclipse.text.edits.TextEdit;
import org.eclipse.ui.PlatformUI;

/**
 * Formats Java source files using Eclipse's code formatter with project-specific settings.
 *
 * <p>Accepts an absolute filesystem path to a {@code .java} file, or to a directory together
 * with {@code recursive: true}. Only the lines that differ from git HEAD are formatted, so an
 * existing file keeps its other lines as committed; a file new to git, or {@code wholeFile:
 * true}, is formatted as a whole.</p>
 */
public class FormatCodeTool implements Tool {

	/** A hunk header of {@code git diff -U0}; the groups are the first new line and the line count. */
	private static final Pattern HUNK = Pattern.compile("^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,(\\d+))? @@", Pattern.MULTILINE);

	@Override
	public Object execute(Map<String, Object> arguments) throws Exception {
		String path = (String) arguments.get("path");
		if (path == null || path.isBlank()) {
			throw new IllegalArgumentException("Required parameter 'path' is missing");
		}
		return PlatformUI.getWorkbench().getDisplay().syncCall(() -> {
			try {
				return formatPath(path, Boolean.TRUE.equals(arguments.get("wholeFile")),
						Boolean.TRUE.equals(arguments.get("recursive")));
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		});
	}

	/**
	 * Formats all Java files at the given path.
	 */
	private Map<String, Object> formatPath(String path, boolean wholeFile, boolean recursive) throws Exception {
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
			throw new IllegalArgumentException(
					"'" + path + "' is a directory; pass recursive: true to format every Java file below it");
		}

		List<ICompilationUnit> units = collectCompilationUnits(resource);
		List<String> formattedFiles = new ArrayList<>();
		List<String> notFormattable = new ArrayList<>();
		int unchanged = 0;

		for (ICompilationUnit cu : units) {
			// a file written outside Eclipse: without this the stale copy would be formatted
			cu.getResource().refreshLocal(IResource.DEPTH_ZERO, new NullProgressMonitor());
			Boolean changed = formatCompilationUnit(cu, wholeFile);
			if (changed == null) {
				notFormattable.add(cu.getElementName());
			} else if (changed) {
				formattedFiles.add(cu.getElementName());
			} else {
				unchanged++;
			}
		}

		Map<String, Object> result = new HashMap<>();
		result.put("status", "formatted");
		result.put("fileCount", formattedFiles.size());
		result.put("files", formattedFiles);
		result.put("unchanged", unchanged);
		if (!notFormattable.isEmpty()) {
			result.put("notFormattable", notFormattable);
		}
		return result;
	}

	/**
	 * Formats a single compilation unit using project-specific formatter settings.
	 *
	 * @return {@code true} if the file was modified, {@code false} if nothing had to change,
	 *         {@code null} if the formatter could not process the source (a syntax error)
	 */
	private Boolean formatCompilationUnit(ICompilationUnit cu, boolean wholeFile) throws Exception {
		Map<String, String> options = cu.getJavaProject().getOptions(true);
		CodeFormatter formatter = ToolFactory.createCodeFormatter(options);
		String source = cu.getBuffer().getContents();
		IRegion[] regions = wholeFile ? null : changedRegions(cu, source);
		if (regions == null) {
			regions = new IRegion[] { new Region(0, source.length()) };
		} else if (regions.length == 0) {
			return false;
		}
		TextEdit edit = formatter.format(CodeFormatter.K_COMPILATION_UNIT | CodeFormatter.F_INCLUDE_COMMENTS,
				source, regions, 0, "\n");

		if (edit == null) {
			return null;
		}
		if (!edit.hasChildren() && edit.getLength() == 0) {
			return false;
		}

		cu.applyTextEdit(edit, new NullProgressMonitor());
		cu.save(new NullProgressMonitor(), true);
		return true;
	}

	/**
	 * Returns the regions of the lines that differ from git HEAD, so that formatting leaves the
	 * rest of an existing file as committed.
	 *
	 * @return the changed regions (none if the file equals HEAD), or {@code null} when the whole
	 *         file is to be formatted: it is new to git or not in a git repository
	 */
	private static IRegion[] changedRegions(ICompilationUnit cu, String source) throws Exception {
		File file = cu.getResource().getLocation().toFile();
		String diff = git(file, "diff", "-U0", "--no-color", "HEAD", "--", file.getName());
		if (diff == null) {
			return null;
		}
		if (diff.isEmpty()) {
			// an untracked file has no diff either
			return git(file, "ls-files", "--error-unmatch", "--", file.getName()) == null ? null : new IRegion[0];
		}

		Document document = new Document(source);
		List<IRegion> regions = new ArrayList<>();
		Matcher hunk = HUNK.matcher(diff);
		while (hunk.find()) {
			int firstLine = Integer.parseInt(hunk.group(1));
			int lineCount = hunk.group(2) == null ? 1 : Integer.parseInt(hunk.group(2));
			if (lineCount == 0) {
				continue; // lines were only removed
			}
			int start = document.getLineOffset(firstLine - 1);
			IRegion lastLine = document.getLineInformation(firstLine + lineCount - 2);
			regions.add(new Region(start, lastLine.getOffset() + lastLine.getLength() - start));
		}
		return regions.toArray(IRegion[]::new);
	}

	/**
	 * Runs git in the file's directory.
	 *
	 * @return its output, or {@code null} when git fails (no repository, no HEAD, untracked file)
	 */
	private static String git(File file, String... arguments) throws IOException, InterruptedException {
		List<String> command = new ArrayList<>(List.of("git"));
		command.addAll(List.of(arguments));
		Process process = new ProcessBuilder(command)
				.directory(file.getParentFile())
				.redirectError(ProcessBuilder.Redirect.DISCARD)
				.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		return process.waitFor() == 0 ? output : null;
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
