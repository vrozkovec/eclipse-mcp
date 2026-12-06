package com.eclipse.mcp.server.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.ITypeHierarchy;
import org.eclipse.jdt.core.JavaCore;

/**
 * Lists the supertypes of a type and all its subtypes and implementors in the workspace
 * (Eclipse's Type Hierarchy, F4). Unlike a text search it sees every project of the workspace,
 * anonymous classes, and subtypes that extend the type indirectly.
 */
public class TypeHierarchyTool implements Tool {

    private static final int MAX_SUBTYPES = 300;

    @Override
    public Object execute(Map<String, Object> arguments) throws Exception {
        if (!(arguments.get("typeName") instanceof String typeName) || typeName.isBlank()) {
            throw new IllegalArgumentException("typeName is required");
        }
        String projectName = arguments.get("projectName") instanceof String name && !name.isBlank() ? name : null;

        IType type = findType(typeName.strip(), projectName);
        ITypeHierarchy hierarchy = type.newTypeHierarchy(new NullProgressMonitor());
        IType[] subtypes = hierarchy.getAllSubtypes(type);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("typeName", type.getFullyQualifiedName());
        result.put("supertypes", Arrays.stream(hierarchy.getAllSupertypes(type)).map(IType::getFullyQualifiedName).toList());
        result.put("subtypeCount", subtypes.length);
        List<Map<String, Object>> listed = new ArrayList<>();
        for (int i = 0; i < subtypes.length && i < MAX_SUBTYPES; i++) {
            IType subtype = subtypes[i];
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("typeName", subtype.getFullyQualifiedName());
            if (subtype.isBinary()) {
                entry.put("jar", subtype.getPath().lastSegment());
            } else {
                entry.put("file", subtype.getResource().getLocation().toOSString());
            }
            listed.add(entry);
        }
        result.put("subtypes", listed);
        return result;
    }

    /**
     * Finds the type in the named project, or in the first project that has it; a type declared
     * in the workspace wins over the same name found in a jar.
     */
    private static IType findType(String typeName, String projectName) throws Exception {
        List<IJavaProject> projects = new ArrayList<>();
        if (projectName != null) {
            IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
            if (!project.exists() || !project.isOpen()) {
                throw new IllegalArgumentException("Project not found or not open: " + projectName);
            }
            projects.add(JavaCore.create(project));
        } else {
            projects.addAll(List.of(JavaCore.create(ResourcesPlugin.getWorkspace().getRoot()).getJavaProjects()));
        }

        IType fromJar = null;
        for (IJavaProject project : projects) {
            IType type = project.findType(typeName);
            if (type != null && !type.isBinary()) {
                return type;
            }
            if (fromJar == null) {
                fromJar = type;
            }
        }
        if (fromJar == null) {
            throw new IllegalArgumentException("Type '" + typeName + "' not found"
                    + (projectName != null ? " on the classpath of project " + projectName : " in the workspace"));
        }
        return fromJar;
    }
}
