package com.eclipse.mcp.server.tools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMember;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.IJavaSearchScope;
import org.eclipse.jdt.core.search.SearchEngine;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jdt.core.search.SearchParticipant;
import org.eclipse.jdt.core.search.SearchPattern;
import org.eclipse.jdt.core.search.SearchRequestor;
import org.eclipse.core.resources.IProject;

/**
 * MCP tool that finds all references to a Java element (type, method, or field)
 * in the sources of the workspace projects. Equivalent to Eclipse's Ctrl+Shift+G (Find References).
 */
public class FindReferencesTool implements Tool {

	@Override
	public Object execute(Map<String, Object> arguments) throws Exception {
		String elementName = (String) arguments.get("elementName");
		String elementType = (String) arguments.getOrDefault("elementType", "type");
		String projectScope = (String) arguments.get("projectScope");
		Boolean caseSensitive = (Boolean) arguments.getOrDefault("caseSensitive", true);

		if (elementName == null || elementName.trim().isEmpty()) {
			throw new IllegalArgumentException("elementName is required");
		}

		int searchFor = mapElementType(elementType);

		return findReferences(elementName, searchFor, projectScope, caseSensitive);
	}

	private int mapElementType(String elementType) {
		return switch (elementType) {
			case "method" -> IJavaSearchConstants.METHOD;
			case "field" -> IJavaSearchConstants.FIELD;
			case "type" -> IJavaSearchConstants.TYPE;
			default -> throw new IllegalArgumentException(
					"Invalid elementType: '" + elementType + "'. Must be 'type', 'method', or 'field'");
		};
	}

	private List<Map<String, Object>> findReferences(String elementName, int searchFor,
			String projectScope, boolean caseSensitive) throws CoreException {

		List<Map<String, Object>> results = new ArrayList<>();

		// without R_ERASURE_MATCH the search drops calls of generic methods (<T> T get(Class<T>, Object)) and every
		// reference through a parameterized type (IModel<Foo>.getObject(), List<String>); Eclipse's own search sets it too
		int matchRule = SearchPattern.R_PATTERN_MATCH | SearchPattern.R_ERASURE_MATCH;
		if (caseSensitive) {
			matchRule |= SearchPattern.R_CASE_SENSITIVE;
		}

		SearchPattern pattern = SearchPattern.createPattern(
				elementName,
				searchFor,
				IJavaSearchConstants.REFERENCES,
				matchRule);

		if (pattern == null) {
			throw new IllegalArgumentException("Invalid search pattern: " + elementName);
		}

		IJavaSearchScope scope = createSearchScope(projectScope);

		SearchRequestor requestor = new SearchRequestor() {
			@Override
			public void acceptSearchMatch(SearchMatch match) throws CoreException {
				if (!(match.getElement() instanceof IJavaElement element)) {
					return;
				}
				Map<String, Object> result = new LinkedHashMap<>();
				result.put("project", element.getJavaProject().getElementName());

				String file = match.getResource().getFullPath().toString();
				if (element.getAncestor(IJavaElement.COMPILATION_UNIT) instanceof ICompilationUnit cu && cu.getSource() != null) {
					String source = cu.getSource();
					int offset = match.getOffset();
					int lineStart = source.lastIndexOf('\n', offset - 1) + 1;
					int lineEnd = source.indexOf('\n', offset);
					file += ":" + (source.substring(0, lineStart).lines().count() + 1);
					result.put("text", source.substring(lineStart, lineEnd < 0 ? source.length() : lineEnd).trim());
				}
				result.put("file", file);

				// a lambda is a type with one method in the Java model: report the method it is written in
				IJavaElement enclosing = element;
				while (enclosing instanceof IMethod m && m.isLambdaMethod() || enclosing instanceof IType t && t.isLambda()) {
					enclosing = enclosing.getParent();
				}
				result.put("in", enclosing instanceof IMember member && member.getDeclaringType() != null
						? member.getDeclaringType().getElementName() + "#" + member.getElementName()
						: enclosing.getElementName());
				if (match.getAccuracy() != SearchMatch.A_ACCURATE) {
					result.put("inaccurate", true);
				}

				results.add(result);
			}
		};

		new SearchEngine().search(
				pattern,
				new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() },
				scope,
				requestor,
				null);

		return results;
	}

	private IJavaSearchScope createSearchScope(String projectScope) throws CoreException {
		if (projectScope != null && !projectScope.trim().isEmpty()) {
			IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectScope);
			if (!project.exists() || !project.isOpen()) {
				throw new IllegalArgumentException("Project not found or not open: " + projectScope);
			}
			IJavaProject javaProject = JavaCore.create(project);
			return SearchEngine.createJavaSearchScope(new IJavaElement[] { javaProject }, IJavaSearchScope.SOURCES);
		}

		IJavaProject[] projects = JavaCore.create(
				ResourcesPlugin.getWorkspace().getRoot()).getJavaProjects();
		return SearchEngine.createJavaSearchScope(projects, IJavaSearchScope.SOURCES);
	}
}
