package com.eclipse.mcp.server.handlers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ToolsListHandler implements MCPRequestHandler {

    @Override
    public Object handle(Object params) throws Exception {
        List<Map<String, Object>> tools = new ArrayList<>();
        
        tools.add(createTool(
            "find_type",
            "Find Java types by name",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "typeName", Map.of(
                        "type", "string",
                        "description", "Name or pattern of the type to find"
                    ),
                    "caseSensitive", Map.of(
                        "type", "boolean",
                        "description", "Whether the search should be case sensitive",
                        "default", false
                    )
                ),
                "required", List.of("typeName")
            )
        ));
        
        tools.add(createTool(
            "find_resource",
            "Find resources by name or path",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "resourceName", Map.of(
                        "type", "string",
                        "description", "Name or pattern of the resource to find"
                    ),
                    "fileExtension", Map.of(
                        "type", "string",
                        "description", "Filter by file extension (optional)"
                    )
                ),
                "required", List.of("resourceName")
            )
        ));
        
        tools.add(createTool(
            "run_tests",
            "Launch JUnit tests in run mode (fire-and-forget; does not wait for results — use run_test_class " +
            "for per-test outcomes). Always uses Eclipse JDT's JUnit 6 loader and runs with -ea. Scope is chosen by which " +
            "optional argument is set: testClass (single class, optionally narrowed by testMethod), " +
            "packageName (all tests directly in that package — picks the test source root when both src/main " +
            "and src/test contain the package), or neither (all tests in the whole project). testClass and " +
            "packageName are mutually exclusive.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the project containing the tests"
                    ),
                    "testClass", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of a single test class to run (optional). Mutually exclusive with packageName."
                    ),
                    "packageName", Map.of(
                        "type", "string",
                        "description", "Fully qualified package name to run all tests in (e.g., 'com.example.foo'). Only direct contents of the package — subpackages are not included. Mutually exclusive with testClass."
                    ),
                    "testMethod", Map.of(
                        "type", "string",
                        "description", "Specific test method to run within testClass (optional; ignored if testClass is not set)"
                    )
                ),
                "required", List.of("projectName")
            )
        ));
        
        tools.add(createTool(
            "run_test_class",
            "Launch a single JUnit test class (optionally a specific method) in the Eclipse JUnit runner " +
            "and block until the session finishes. Before the launch the project is refreshed from disk and " +
            "built, so the run sees the saved sources. " +
            "Always uses Eclipse JDT's JUnit 6 loader (org.eclipse.jdt.junit.loader.junit6). Eclipse keeps " +
            "separate loaders for JUnit 5 and JUnit 6 — each loader's pre-launch check rejects mismatched " +
            "major versions, so a project must have JUnit 6 on its build path. " +
            "Returns the counts (passed/failed/errored/ignored/total), the tests that did not pass with their " +
            "failure traces (passed tests are only counted), the elapsed time, logFile (the console output of " +
            "the run: stdout, stderr, logging) and status: completed, timeout (the test JVM was ended), or " +
            "jvm_exited (the JVM ended without a finished test session: it failed at startup, a test called System.exit or it was stopped; exitValue " +
            "and logTail say why).",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Eclipse project containing the test class"
                    ),
                    "className", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the test class (e.g., 'com.example.MyTest')"
                    ),
                    "testMethod", Map.of(
                        "type", "string",
                        "description", "Specific test method to run within the class (optional). Provide just the method name, not 'Class.method'. A name the class and its supertypes do not declare is an error."
                    ),
                    "vmArguments", Map.of(
                        "type", "string",
                        "description", "JVM arguments for this run, appended after the default -ea (pass -da to disable assertions), e.g. '-Dlocal=yeah -DgitBranch=staging'."
                    ),
                    "environment", Map.of(
                        "type", "object",
                        "additionalProperties", Map.of("type", "string"),
                        "description", "Environment variables for this run, e.g. {\"FOO\": \"bar\"}."
                    ),
                    "timeoutSeconds", Map.of(
                        "type", "integer",
                        "description", "Seconds to wait for the session before the test JVM is ended",
                        "default", 300
                    )
                ),
                "required", List.of("projectName", "className")
            )
        ));

        tools.add(createTool(
            "get_problems",
            "Get the compilation errors of a project (the first line of each message). refresh_workspace already returns them after its build.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the project to get problems for"
                    )
                ),
                "required", List.of("projectName")
            )
        ));
        
        tools.add(createTool(
            "source_actions",
            "Generate code like Eclipse's Source menu (Alt+Shift+S) and save the file: the missing getters/setters, a constructor "
                + "using fields, hashCode()/equals(), or toString(). Uses the operations behind Eclipse's own dialogs, so the code "
                + "follows the project's code templates (javadoc comments are always generated), formatter and getter/setter naming. "
                + "hashCode(), equals() and toString() always end up as the last members of the class, in that order (generating "
                + "them moves existing ones there too); getters and setters are inserted before them, a constructor after the fields "
                + "and existing constructors. Returns the signatures of the generated methods. Fails if the file has unsaved changes "
                + "in an Eclipse editor.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "filePath", Map.of(
                        "type", "string",
                        "description", "Absolute filesystem path of the .java file (a workspace path such as /project/src/... as returned by find_type works too)"
                    ),
                    "action", Map.of(
                        "type", "string",
                        "description", "generate_getters_setters: missing accessors, as getter/setter pairs in field order (final fields get no setter); "
                            + "generate_constructor: a public constructor initializing the fields; generate_hashcode_equals: hashCode() and "
                            + "equals() with Objects.hash/Objects.equals; generate_toString: toString() as 'ClassName [field=value, ...]'",
                        "enum", List.of("generate_getters_setters", "generate_constructor", "generate_toString", "generate_hashcode_equals")
                    ),
                    "typeName", Map.of(
                        "type", "string",
                        "description", "Simple or fully qualified name of the type to generate into, e.g. a nested class. Defaults to the file's primary type."
                    ),
                    "fields", Map.of(
                        "type", "array",
                        "items", Map.of("type", "string"),
                        "description", "Names of the fields to use, in this order (the constructor's parameter order). Defaults to the fields "
                            + "Eclipse's dialog preselects: all non-static fields, without transient ones for hashCode/equals and toString, "
                            + "and without final fields that have an initializer for a constructor."
                    ),
                    "replaceExisting", Map.of(
                        "type", "boolean",
                        "description", "generate_hashcode_equals and generate_toString only: regenerate the methods if they already exist. "
                            + "If false, the call fails and the file stays unchanged.",
                        "default", false
                    )
                ),
                "required", List.of("filePath", "action")
            )
        ));
        
        tools.add(createTool(
            "rename_element",
            "Rename a Java type, method or field using Eclipse's refactoring engine (Alt+Shift+R equivalent). Updates references across the whole workspace; renaming a top-level type renames its .java file too. Use rename_package for packages.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "element", Map.of(
                        "type", "string",
                        "description", "Selector for the element to rename. A fully qualified type ('com.example.Bar'), a nested type ('com.example.Bar.Inner'), or a member ('com.example.Bar#doWork', 'com.example.Bar#count'). Overloaded methods need an explicit parameter list: 'com.example.Bar#doWork(String,int)'. Simple type names are not accepted - resolve them with find_type first."
                    ),
                    "newName", Map.of(
                        "type", "string",
                        "description", "New simple name for the element (not qualified), e.g. 'execute'"
                    ),
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Eclipse project containing the element. If omitted, all workspace projects are searched."
                    ),
                    "updateReferences", Map.of(
                        "type", "boolean",
                        "description", "Whether to update references to the element across the workspace",
                        "default", true
                    ),
                    "updateTextualOccurrences", Map.of(
                        "type", "boolean",
                        "description", "Whether to also update matches found in comments and string literals",
                        "default", false
                    )
                ),
                "required", List.of("element", "newName")
            )
        ));

        tools.add(createTool(
            "move_element",
            "Move a Java class to another package using Eclipse's refactoring engine (Alt+Shift+V equivalent). Moves the .java file, rewrites its package declaration, and updates imports and references across the workspace. The destination is resolved within the same source folder as the class being moved; moving between projects is not supported.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "element", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the top-level class to move, e.g. 'com.example.Bar'. Nested types cannot be moved directly."
                    ),
                    "destination", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the destination package, e.g. 'com.example.util'"
                    ),
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Eclipse project containing the class. If omitted, all workspace projects are searched."
                    ),
                    "updateReferences", Map.of(
                        "type", "boolean",
                        "description", "Whether to update references to the class across the workspace",
                        "default", true
                    ),
                    "createDestination", Map.of(
                        "type", "boolean",
                        "description", "Create the destination package if it does not exist. Off by default so that a mistyped package name is reported rather than silently created.",
                        "default", false
                    )
                ),
                "required", List.of("element", "destination")
            )
        ));
        
        tools.add(createTool(
            "maven_goal",
            "Run Maven goals on a project via an m2e launch (same as Run As > Maven build; external JVM using the workspace Maven runtime). Blocks until the build finishes or times out, then returns the exit code, BUILD SUCCESS/FAILURE detection and the tail of the Maven output. goals ['clean'] is equivalent to the Eclipse 'Maven clean' launch shortcut.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Maven project"
                    ),
                    "goals", Map.of(
                        "type", "array",
                        "items", Map.of("type", "string"),
                        "description", "Maven goals/phases for a single invocation, e.g. ['clean'] or ['clean', 'install']"
                    ),
                    "timeoutSeconds", Map.of(
                        "type", "integer",
                        "description", "Maximum seconds to wait before the Maven process is terminated",
                        "default", 300
                    )
                ),
                "required", List.of("projectName", "goals")
            )
        ));
        
        tools.add(createTool(
            "maven_update_project",
            "Update Maven project configuration",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Maven project to update"
                    ),
                    "forceUpdate", Map.of(
                        "type", "boolean",
                        "description", "Force update of snapshots/releases",
                        "default", false
                    )
                ),
                "required", List.of("projectName")
            )
        ));

        tools.add(createTool(
            "maven_import_project",
            "Import an existing Maven project from a filesystem path into the workspace — the headless "
                + "equivalent of File > Import > Existing Maven Projects. Scans the directory recursively for "
                + "pom.xml files and imports the project including all nested modules of a multi-module build. "
                + "Projects already in the workspace (same location) are skipped. Blocks until the import "
                + "finishes — a first import may take minutes while dependencies resolve; Eclipse may keep "
                + "building afterwards (poll with get_build_status). Returns per-project entries with status "
                + "imported, skipped_existing, or not_imported.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "path", Map.of(
                        "type", "string",
                        "description", "Absolute filesystem path to the project directory to scan, or to a pom.xml file (its parent directory is used)"
                    )
                ),
                "required", List.of("path")
            )
        ));

        tools.add(createTool(
            "find_references",
            "Find every reference to a Java type, method or field (Ctrl+Shift+G) in the sources of all workspace projects. "
                + "Use it instead of grep to find the callers of a method: it matches by resolved type, whatever the receiver "
                + "is called, includes method references (Foo::bar) and works for methods of library (jar) types, e.g. "
                + "'org.hibernate.Session.refresh'. It does not see names in strings, .html, .properties or XML: grep those. "
                + "Returns per hit: project, file:line, the enclosing Type#member and the source line.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "elementName", Map.of(
                        "type", "string",
                        "description", "'pkg.Type' for a type, 'pkg.Type.member' for a method or field, 'pkg.Type.method(ParamType)' for one "
                            + "overload. A simple name matches the members of that name in every type."
                    ),
                    "elementType", Map.of(
                        "type", "string",
                        "description", "Type of the element: 'type', 'method', or 'field'",
                        "enum", List.of("type", "method", "field"),
                        "default", "type"
                    ),
                    "projectScope", Map.of(
                        "type", "string",
                        "description", "Limit search to a specific project (optional)"
                    ),
                    "caseSensitive", Map.of(
                        "type", "boolean",
                        "description", "Whether the search should be case sensitive",
                        "default", true
                    )
                ),
                "required", List.of("elementName")
            )
        ));

        tools.add(createTool(
            "analyze_type_dependencies",
            "Analyze all type dependencies of a Java type. Returns all types referenced in the source, grouped by package and source (project/JAR). Useful for understanding what a type depends on before extracting it to another project.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "typeName", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the type to analyze (e.g., 'com.example.MyClass')"
                    ),
                    "excludePackages", Map.of(
                        "type", "array",
                        "items", Map.of("type", "string"),
                        "description", "Package prefixes to flag as problematic dependencies (e.g., ['org.hibernate', 'com.google.inject'])"
                    ),
                    "includeTransitive", Map.of(
                        "type", "boolean",
                        "description", "Whether to recursively analyze project-local dependencies (capped at 100 types)",
                        "default", false
                    )
                ),
                "required", List.of("typeName")
            )
        ));

        tools.add(createTool(
            "clean_workspace",
            "Clean projects in the workspace (Project > Clean). If projectName is provided, only that project is cleaned. "
                + "Otherwise all open projects are cleaned. Returns at once; poll get_build_status for the rebuild. "
                + "If mavenClean is true, 'mvn clean' is run first via an m2e launch. The project and every open project "
                + "nested inside it (an aggregator's modules) are then refreshed from disk and cleaned, and once Eclipse's "
                + "rebuild has finished they are refreshed and cleaned again, so that sources the Maven builder regenerates "
                + "during the rebuild (e.g. JPA metamodels) get compiled. In this mode the call blocks until the second "
                + "rebuild finishes (up to 5 minutes after Maven) and also returns building (true only if that wait timed "
                + "out) and errors (error markers left in the cleaned projects).",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of a specific project to clean. If omitted, all open projects are cleaned."
                    ),
                    "mavenClean", Map.of(
                        "type", "boolean",
                        "description", "Run 'mvn clean' on the target project(s) first, then refresh and clean them twice, waiting for each rebuild (see the tool description). Projects without the Maven nature are skipped. Runs sequentially - slow on large workspaces; prefer passing projectName (an aggregator project cleans all its modules in one run).",
                        "default", false
                    )
                )
            )
        ));

        tools.add(createTool(
            "list_projects",
            "List all projects in the Eclipse workspace with their name, location, and open status.",
            Map.of(
                "type", "object",
                "properties", Map.of()
            )
        ));

        tools.add(createTool(
            "resolve_project",
            "Resolve an absolute filesystem path to the Eclipse workspace project that contains it. Returns the project name, location, and open status. Useful for determining which projectName to pass to tools like get_problems, clean_workspace, or refresh_workspace.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "path", Map.of(
                        "type", "string",
                        "description", "Absolute filesystem path to resolve (e.g., '/speedy/dev/name.berries/wicket-common/src/main/java')"
                    )
                ),
                "required", List.of("path")
            )
        ));

        tools.add(createTool(
            "refresh_workspace",
            "Refresh projects from disk (F5), build what changed and return when the build is done, so the class files match the saved sources: no polling of get_build_status is needed afterwards. With projectName only that project is refreshed and its errors are returned (errors, errorCount); without it all open projects are refreshed and only errorCount is returned.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of a specific project to refresh. If omitted, all open projects are refreshed."
                    )
                )
            )
        ));

        tools.add(createTool(
            "debug_relaunch",
            "Relaunch a launch configuration in debug mode: the most recently launched one, or configurationName. "
                + "Equivalent to Ctrl+F2 (Terminate) followed by F11 (Debug Last Launched). By default it first stops only the "
                + "running instances of that configuration, so other Java applications keep running (see terminate). "
                + "Each launch writes its console output to its own new file, returned as logFile: read that file, not the "
                + "configuration's Output File. With waitForLog the call returns once a log line matches (e.g. the server's "
                + "'Started' line), so no loop over the log file is needed. Running instances are stopped for real first: a "
                + "process that survives Terminate is killed, so its port is free. "
                + "Optional one-off vmArguments / programArguments / environment apply to this "
                + "launch only. The saved launch configuration is never modified: the tool launches an unsaved copy of it, "
                + "which also means the launch is not added to Eclipse's launch history (F11, Run History).",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "configurationName", Map.of(
                        "type", "string",
                        "description", "Name of a specific launch configuration to use. If omitted, the most recently launched "
                            + "configuration is used; the call is then refused while applications of several configurations are running."
                    ),
                    "terminate", Map.of(
                        "type", "string",
                        "enum", List.of("same", "all", "none"),
                        "description", "Which running Java applications to stop before launching: 'same' (default) stops the running "
                            + "instances of the relaunched configuration; 'all' stops every running Java application except attached "
                            + "remote debug sessions; 'none' starts alongside them, e.g. a second instance with vmArguments '-Dport=8081'."
                    ),
                    "vmArguments", Map.of(
                        "type", "string",
                        "description", "Extra JVM arguments for this launch only, appended after the configuration's own VM arguments, "
                            + "e.g. '-Dport=8081 -Xmx2g'. The JVM honours the last occurrence of a -D or -X option, so this also "
                            + "overrides values set in the configuration. Eclipse variables such as ${workspace_loc} are expanded."
                    ),
                    "programArguments", Map.of(
                        "type", "string",
                        "description", "Extra program arguments for this launch only, appended after the configuration's own program arguments."
                    ),
                    "environment", Map.of(
                        "type", "object",
                        "additionalProperties", Map.of("type", "string"),
                        "description", "Environment variables for this launch only, e.g. {\"FOO\": \"bar\"}. Added to the configuration's own, "
                            + "replacing variables of the same name."
                    ),
                    "waitForLog", Map.of(
                        "type", "string",
                        "description", "Regular expression. The call waits until a line of the launch log contains a match and returns "
                            + "it as waitForLog.line; if the process ends or timeoutSeconds pass first, it returns matched: false, "
                            + "processEnded and the last 40 log lines."
                    ),
                    "timeoutSeconds", Map.of(
                        "type", "integer",
                        "description", "Seconds to wait for waitForLog",
                        "default", 120
                    )
                )
            )
        ));

        tools.add(createTool(
            "get_build_status",
            "Report what Eclipse is doing: build-in-progress flag, auto-build status, error/warning counts, the running jobs, and ui: whether the UI thread answers, the title of an open modal dialog, and the UI thread's stack when it is stuck. It never waits for the UI thread, so call it when another EclipseMCP call hangs. Not needed after refresh_workspace, which waits for the build itself.",
            Map.of(
                "type", "object",
                "properties", Map.of()
            )
        ));

        tools.add(createTool(
            "stop_java_application",
            "Stop running Java applications (local apps, JUnit runs): all of them, or only the running instances of one launch "
                + "configuration. External tools and other non-Java launches are left untouched; stopping all also leaves attached "
                + "remote debug sessions attached. Equivalent to Ctrl+F2 (Terminate): stopped launches stay in the Debug view, so "
                + "debug_relaunch can still relaunch them. The call returns when the processes are gone (one that survives "
                + "Terminate for 5 seconds is killed), so their ports are free. The result lists the applications that are still running.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "configurationName", Map.of(
                        "type", "string",
                        "description", "Name of the launch configuration whose running instances to stop (exact match, as listed by "
                            + "list_running_applications). If omitted, all running Java applications are stopped."
                    )
                )
            )
        ));

        tools.add(createTool(
            "list_running_applications",
            "List the Java applications currently running from Eclipse (local apps, JUnit runs, remote debug sessions) without "
                + "starting or stopping anything. Each entry has configurationName, launchType, launchMode (run/debug), pid, "
                + "launchedAt and logFile, the file its console output is written to. A debug launch that took a hot code "
                + "replace also has hotSwap: when the last one happened and its result (succeeded; failed: the application "
                + "still runs the old code and needs a relaunch; obsoleteMethods). Pass configurationName to "
                + "stop_java_application or debug_relaunch.",
            Map.of(
                "type", "object",
                "properties", Map.of()
            )
        ));

        tools.add(createTool(
            "cleanup_code",
            "Run Eclipse's 'Source > Clean Up' on Java source files using the project's cleanup profile. Applies code modernization rules like adding @Override, converting to enhanced for-loops, using lambda expressions, pattern matching instanceof, removing unnecessary casts, and more. Accepts a path to a single .java file or a directory (recursively).",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "path", Map.of(
                        "type", "string",
                        "description", "Absolute filesystem path to a .java file or directory containing Java files"
                    )
                ),
                "required", List.of("path")
            )
        ));

        tools.add(createTool(
            "format_code",
            "Format Java source files using Eclipse's code formatter with project-specific settings (e.g., EclipseCodeStyle.xml). Only the lines that differ from git HEAD are formatted, so the rest of an existing file stays as committed; a file new to git is formatted as a whole. Returns files (changed), unchanged (count of files that needed nothing) and notFormattable (syntax errors).",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "path", Map.of(
                        "type", "string",
                        "description", "Absolute filesystem path to a .java file, or to a directory when recursive is true"
                    ),
                    "wholeFile", Map.of(
                        "type", "boolean",
                        "description", "Format every line, also the ones unchanged since git HEAD",
                        "default", false
                    ),
                    "recursive", Map.of(
                        "type", "boolean",
                        "description", "Required to format every Java file below a directory",
                        "default", false
                    )
                ),
                "required", List.of("path")
            )
        ));

        tools.add(createTool(
            "organize_imports",
            "Organize imports in Java source files using Eclipse's import organizer with project-specific settings. Removes unused imports, adds missing ones, and sorts them according to project preferences. A simple name shared by several types (StringUtils, Predicate, Form) gets no import: the result lists it under ambiguous with its candidates; write that import by hand.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "path", Map.of(
                        "type", "string",
                        "description", "Absolute filesystem path to a .java file, or to a directory when recursive is true"
                    ),
                    "recursive", Map.of(
                        "type", "boolean",
                        "description", "Required to organize the imports of every Java file below a directory",
                        "default", false
                    )
                ),
                "required", List.of("path")
            )
        ));

        tools.add(createTool(
            "rename_package",
            "Rename a Java package using Eclipse's refactoring engine. Updates the package declaration in all files, rewrites import statements across the workspace, and moves files to the new directory structure. Optionally renames sub-packages.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "packageName", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the package to rename (e.g., 'com.example.old')"
                    ),
                    "newPackageName", Map.of(
                        "type", "string",
                        "description", "Fully qualified new package name (e.g., 'com.example.renamed')"
                    ),
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Eclipse project containing the package. If omitted, all workspace projects are searched."
                    ),
                    "renameSubpackages", Map.of(
                        "type", "boolean",
                        "description", "Whether to also rename sub-packages (e.g., com.example.old.util -> com.example.renamed.util)",
                        "default", true
                    )
                ),
                "required", List.of("packageName", "newPackageName")
            )
        ));

        tools.add(createTool(
            "add_breakpoint",
            "Set a breakpoint that records and continues, in the running debug launches of one configuration (start the "
                + "application with debug_relaunch). A hit never suspends anything: it records the thread, the top 15 stack "
                + "frames, the local variables and the fields of 'this' in the top frame, and the given expressions, then the "
                + "program runs on. Read the hits with get_breakpoint_hits. The breakpoint exists only in that launch: other "
                + "applications never hit it and it does not show in Eclipse's Breakpoints view. Give typeName and line for a "
                + "line breakpoint, or exception for every throw of that exception type (caught or uncaught, subclasses included). "
                + "Recorded values call no method of the program: primitives, strings, boxed values and enum constants show their "
                + "value, any other object shows as 'Type (id=n)'. Put what must be called into expressions, e.g. "
                + "'order.getCustomer().getName()', 'list.size()', 'String.valueOf(entity)'.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "configurationName", Map.of(
                        "type", "string",
                        "description", "Name of the launch configuration whose running debug launches get the breakpoint"
                    ),
                    "typeName", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the top-level class of the source file, e.g. 'com.example.OrderService'. "
                            + "Lines inside its nested, anonymous and lambda code are found through it."
                    ),
                    "line", Map.of(
                        "type", "integer",
                        "description", "Line number in the source file (1-based). It must hold executable code."
                    ),
                    "exception", Map.of(
                        "type", "string",
                        "description", "Fully qualified exception type, e.g. 'java.lang.IllegalStateException'. Instead of typeName and line."
                    ),
                    "condition", Map.of(
                        "type", "string",
                        "description", "Java boolean expression evaluated in the frame of the hit; only hits where it is true are recorded. "
                            + "An error in it is reported in the hit instead of stopping the program."
                    ),
                    "expressions", Map.of(
                        "type", "array",
                        "items", Map.of("type", "string"),
                        "description", "Java expressions evaluated in the frame of the hit, each reported with its value or its error. "
                            + "They run inside the application, so they can have side effects."
                    ),
                    "maxHits", Map.of(
                        "type", "integer",
                        "description", "The breakpoint is taken out after this many recorded hits (at most 50)",
                        "default", 5
                    )
                ),
                "required", List.of("configurationName")
            )
        ));

        tools.add(createTool(
            "get_breakpoint_hits",
            "Return the hits that the breakpoints of add_breakpoint recorded since the last call (each hit is returned once), "
                + "and the state of the configuration's breakpoints: installed (false while the class is not loaded or when the "
                + "line holds no code), hits and maxHits. With waitSeconds the call waits for the first hit, so trigger the code "
                + "path first (a request in the background) or right after.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "configurationName", Map.of(
                        "type", "string",
                        "description", "Name of the launch configuration given to add_breakpoint"
                    ),
                    "waitSeconds", Map.of(
                        "type", "integer",
                        "description", "Seconds to wait for a first hit when none is recorded yet (at most 100)",
                        "default", 0
                    )
                ),
                "required", List.of("configurationName")
            )
        ));

        tools.add(createTool(
            "remove_breakpoints",
            "Remove every breakpoint that add_breakpoint set for one launch configuration, and drop its hits that were not "
                + "fetched. Breakpoints also end by themselves after maxHits and when the launch ends.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "configurationName", Map.of(
                        "type", "string",
                        "description", "Name of the launch configuration given to add_breakpoint"
                    )
                ),
                "required", List.of("configurationName")
            )
        ));

        tools.add(createTool(
            "thread_dump",
            "Write a thread dump (jcmd Thread.print -l) of the running launches of one configuration to a file: the stack of "
                + "every thread, the locks it holds and waits for, and any deadlock. Use it when an application, a request or a "
                + "test run hangs. Works for applications and JUnit runs in run or debug mode and suspends nothing. Returns "
                + "the file, the thread count and the deadlock section if there is one; read or grep the file for the stacks.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "configurationName", Map.of(
                        "type", "string",
                        "description", "Name of the launch configuration, as listed by list_running_applications"
                    )
                ),
                "required", List.of("configurationName")
            )
        ));

        tools.add(createTool(
            "get_source",
            "Get the source of a type as one project sees it. For a library type this is the source attached to the jar on "
                + "that project's classpath, so it is the version the project runs (use it instead of unzipping a sources jar "
                + "or reading a checkout of the library). With member, the source of the methods (all overloads) and the field "
                + "of that name is returned inline. Without member, a library type's source file is written to "
                + "/data/tmp/eclipse/sources/ and its path returned as file (read or grep it); a workspace type returns the "
                + "path of its own file. jar names the archive a library type comes from.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Name of the Eclipse project whose classpath decides which version of the type is meant"
                    ),
                    "typeName", Map.of(
                        "type", "string",
                        "description", "Fully qualified type name, e.g. 'org.apache.wicket.Component'; a nested type as 'pkg.Outer.Inner'"
                    ),
                    "member", Map.of(
                        "type", "string",
                        "description", "Name of a method or field of the type (a constructor by the type's simple name)"
                    )
                ),
                "required", List.of("projectName", "typeName")
            )
        ));

        tools.add(createTool(
            "type_hierarchy",
            "List the supertypes of a type and all its subtypes and implementors across the whole workspace (Eclipse's Type "
                + "Hierarchy, F4): every project, indirect subtypes, anonymous classes ('Outer$1') and subtypes in jars. Use it "
                + "instead of grepping for 'extends X' / 'implements X'. Each subtype has its file (or the jar's name); "
                + "subtypeCount is the total, the list holds at most 300.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "typeName", Map.of(
                        "type", "string",
                        "description", "Fully qualified name of the class or interface"
                    ),
                    "projectName", Map.of(
                        "type", "string",
                        "description", "Project to look the type up in. If omitted, the first project that has it is used "
                            + "(a type declared in the workspace wins over one from a jar)."
                    )
                ),
                "required", List.of("typeName")
            )
        ));

        tools.add(createTool(
            "set_commit_message",
            "Put a prepared commit message into Eclipse's Git Staging view for the repository that holds the given path: "
                + "the view is shown and switched to that repository. Nothing is staged or committed; the developer reviews, "
                + "stages and commits. Text the developer typed is never replaced: if the field holds text that this tool did "
                + "not write, the call answers status 'kept' with existingMessage and changes nothing. A message this tool set "
                + "earlier and nobody edited is replaced. Use it at the end of a task, once per repository with changes.",
            Map.of(
                "type", "object",
                "properties", Map.of(
                    "path", Map.of(
                        "type", "string",
                        "description", "Absolute path of the repository's working tree or of any file or folder in it"
                    ),
                    "message", Map.of(
                        "type", "string",
                        "description", "The whole commit message: subject line, blank line, body (wrapped by the caller)"
                    )
                ),
                "required", List.of("path", "message")
            )
        ));

        Map<String, Object> result = new HashMap<>();
        result.put("tools", tools);

        return result;
    }
    
    private Map<String, Object> createTool(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> tool = new HashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("inputSchema", inputSchema);
        return tool;
    }
}