package com.eclipse.mcp.server.tools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.jdt.core.IField;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaCore;

/**
 * Returns the source of a type as one project sees it: for a library type, the source attached
 * to the very jar on that project's classpath, so the code read is the version that runs. A
 * checkout of the library or a sources jar picked by hand can be another version.
 *
 * <p>With {@code member} the source of the methods and the field of that name is returned
 * inline. Without it, a library type's whole source file is written to
 * {@code /data/tmp/eclipse/sources/} and its path returned; a workspace type answers with the
 * path of its own file.</p>
 */
public class GetSourceTool implements Tool {

    private static final int MAX_INLINE_CHARACTERS = 30_000;

    @Override
    public Object execute(Map<String, Object> arguments) throws Exception {
        String projectName = required(arguments, "projectName");
        String typeName = required(arguments, "typeName");
        String member = arguments.get("member") instanceof String string && !string.isBlank() ? string.strip() : null;

        IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
        if (!project.exists() || !project.isOpen()) {
            throw new IllegalArgumentException("Project not found or not open: " + projectName);
        }
        IJavaProject javaProject = JavaCore.create(project);
        IType type = javaProject.exists() ? javaProject.findType(typeName) : null;
        if (type == null) {
            throw new IllegalArgumentException(
                    "Type '" + typeName + "' is not on the classpath of project " + projectName);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("typeName", type.getFullyQualifiedName());
        if (type.isBinary()) {
            result.put("jar", type.getPath().toOSString());
        } else {
            result.put("file", type.getResource().getLocation().toOSString());
        }

        if (member != null) {
            List<String> sources = new ArrayList<>();
            for (IMethod method : type.getMethods()) {
                if (method.getElementName().equals(member)) {
                    sources.add(method.getSource());
                }
            }
            IField field = type.getField(member);
            if (field.exists()) {
                sources.add(field.getSource());
            }
            if (sources.isEmpty()) {
                throw new IllegalArgumentException("No method or field '" + member + "' in " + typeName);
            }
            if (sources.contains(null)) {
                result.put("sourceAttached", false);
            } else {
                String joined = String.join("\n\n", sources);
                result.put("source", joined.length() <= MAX_INLINE_CHARACTERS
                        ? joined
                        : joined.substring(0, MAX_INLINE_CHARACTERS) + "\n… (cut; call without member for the file)");
            }
        } else if (type.isBinary()) {
            // the class file's source is the whole compilation unit, imports included
            String source = type.getClassFile().getSource();
            if (source == null) {
                result.put("sourceAttached", false);
            } else {
                Path directory = Files.createDirectories(LaunchLogs.LOG_DIRECTORY.resolve("sources"));
                Path file = directory.resolve(type.getFullyQualifiedName() + ".java");
                Files.writeString(file, source);
                result.put("file", file.toString());
                result.put("lines", source.lines().count());
            }
        }
        if (Boolean.FALSE.equals(result.get("sourceAttached"))) {
            result.put("hint", "The jar has no source attached. Eclipse attaches it when the class is opened once, "
                    + "or always with Preferences > Maven > Download Artifact Sources.");
        }
        return result;
    }

    private static String required(Map<String, Object> arguments, String key) {
        if (arguments.get(key) instanceof String value && !value.isBlank()) {
            return value.strip();
        }
        throw new IllegalArgumentException(key + " is required");
    }
}
