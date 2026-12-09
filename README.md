# Eclipse MCP Server Plugin

An Eclipse plugin that provides MCP (Model Context Protocol) server functionality, allowing external clients (like Claude Code) to interact with Eclipse IDE features programmatically.

## Features

This plugin exposes **25 tools** through the MCP protocol, covering code search, workspace management, code quality, application lifecycle, and Maven integration.

### Search & Navigation
| Tool | Description | Eclipse Equivalent |
|------|-------------|--------------------|
| `find_type` | Find Java types by name/pattern | Ctrl+Shift+T |
| `find_resource` | Find workspace resources by name/path | Ctrl+Shift+R |
| `find_references` | Find all references to a type, method, or field in the sources of all projects; matches by resolved type, includes method references (`Foo::bar`) and methods of library types (`org.hibernate.Session.refresh`) | Ctrl+Shift+G |
| `get_source` | Source of a type as one project sees it: for a library type the source attached to the jar on that project's classpath (written to `/data/tmp/eclipse/sources/`), or only the methods/field named by `member` | F3 (Open Declaration) |
| `type_hierarchy` | Supertypes of a type and all its subtypes and implementors across the workspace, anonymous classes and jars included | F4 |
| `set_commit_message` | Put a prepared commit message into the Git Staging view of the repository that holds a path. Stages and commits nothing; text the developer typed is never replaced (`status: kept`). Needs EGit | Git Staging view |
| `analyze_type_dependencies` | Analyze all types referenced by a given type, with optional transitive analysis | — |

### Workspace Management
| Tool | Description | Eclipse Equivalent |
|------|-------------|--------------------|
| `list_projects` | List all projects in the workspace with name, location, and open status | — |
| `resolve_project` | Resolve a filesystem path to its containing Eclipse project | — |
| `refresh_workspace` | Refresh projects from disk, build what changed, return when the build is done; lists the errors of a named project | F5 |
| `clean_workspace` | Clean/rebuild projects; optional `mavenClean` runs `mvn clean` first, then refresh + clean of the project and its nested modules twice (the second round compiles sources regenerated during the first rebuild, e.g. JPA metamodels), blocking until the rebuild is done | Project > Clean |
| `get_problems` | Get the compilation errors of a project (first line of each message) | Problems view |
| `get_build_status` | What Eclipse is doing: build flag, error/warning counts, running jobs, and `ui` (does the UI thread answer, open modal dialog, its stack when stuck). Never waits for the UI thread | — |

### Code Quality
| Tool | Description | Eclipse Equivalent |
|------|-------------|--------------------|
| `organize_imports` | Remove unused imports, add missing ones, sort per project settings. Names shared by several types get no import and are returned as `ambiguous` with their candidates. A directory needs `recursive: true` | Ctrl+Shift+O |
| `format_code` | Format Java source files using project-specific formatter settings. Only the lines changed against git HEAD, unless the file is new to git or `wholeFile: true`. A directory needs `recursive: true` | Ctrl+Shift+F |
| `cleanup_code` | Apply Source > Clean Up rules (@Override, lambdas, pattern matching, etc.) | Source > Clean Up |

### Source Actions & Refactoring
| Tool | Description | Eclipse Equivalent |
|------|-------------|--------------------|
| `source_actions` | Generate missing getters/setters, a constructor using fields, hashCode/equals or toString with the project's code templates; hashCode, equals and toString are kept as the last members of the class, in that order | Alt+Shift+S |
| `rename_element` | Rename a type, method or field; updates references workspace-wide and renames the `.java` file of a top-level type | Alt+Shift+R |
| `move_element` | Move a class to another package; rewrites the package declaration and fixes imports workspace-wide | Alt+Shift+V |
| `rename_package` | Rename a package across the workspace | Refactor > Rename |

### Application Lifecycle
| Tool | Description | Eclipse Equivalent |
|------|-------------|--------------------|
| `run_tests` | Run JUnit tests for a project, package, or class, with `-ea` | — |
| `run_test_class` | Refresh and build the project, run a single test class (or method), return the counts, the tests that did not pass and the console `logFile`. Runs with `-ea`; optional `vmArguments` (appended, so `-da` turns assertions off), `environment`, `timeoutSeconds`. Answers `jvm_exited` at once when the test JVM dies; ends the JVM at the timeout | — |
| `debug_relaunch` | Relaunch the last (or named) config in debug mode. First stops only the running instances of that config (`terminate`: `same` by default, `all`, `none`); without a name it refuses while apps of several configs run. Each launch logs to its own file, returned as `logFile`. Optional one-off `vmArguments` / `programArguments` (appended) and `environment` (merged) apply to that run only; the saved config is never modified. `waitForLog` (regex) makes the call return when a log line matches, the process ends or `timeoutSeconds` pass | Ctrl+F2, F11 |
| `stop_java_application` | Stop all running Java applications, or only the instances of one `configurationName`. Stopping all leaves attached remote debug sessions alone; stopped launches stay in the Debug view. Returns when the processes are gone; one that survives Terminate for 5 s is killed | Ctrl+F2 |
| `list_running_applications` | List running Java applications: configuration name, launch type and mode, PID, start time, log file, and `hotSwap` (time and result of the last hot code replace of a debug launch) | Debug view |
| `add_breakpoint` | Line or exception breakpoint in the running debug launches of one configuration that records and continues: thread, stack, locals, fields of `this`, and given expressions. Never suspends; not registered, so invisible in the Breakpoints view and to other launches. Optional `condition`, `expressions`, `maxHits` | — |
| `get_breakpoint_hits` | Return the recorded hits (each once) and the state of the breakpoints; `waitSeconds` waits for the first hit | — |
| `remove_breakpoints` | Remove the capture breakpoints of one configuration | — |
| `thread_dump` | `jcmd Thread.print -l` of the running launches of one configuration into a file under `/data/tmp/eclipse/`; returns the file, the thread count and any deadlock | — |

`debug_relaunch` points each launch's console output at a fresh `/data/tmp/eclipse/eclipse-java-app-<yyyyMMdd-HHmmss>-<config>.log` instead of the configuration's own Output File, so apps running side by side never share a log. The newest 100 of these files are kept; logs of running apps are never deleted. `run_test_class` writes the console of a run to `/data/tmp/eclipse/junit/<configuration>.log`, one file per test configuration, overwritten by the next run.

### Maven Integration
| Tool | Description |
|------|-------------|
| `maven_goal` | Run Maven goals on a project via an m2e launch (`Run As > Maven build`); blocks and returns exit code, BUILD SUCCESS/FAILURE and output tail. `goals: ["clean"]` = the `Maven clean` launch shortcut |
| `maven_update_project` | Update Maven project configuration (Alt+F5) |
| `maven_import_project` | Import an existing Maven project (single or multi-module) from a filesystem path; scans recursively, imports all nested modules, skips already-imported projects (File > Import > Existing Maven Projects) |

## Architecture

The plugin consists of:

- **MCP Server**: JSON-RPC 2.0 compliant TCP server on configurable port (default: 8099)
- **Tool System**: Modular tool implementations for each Eclipse feature
- **Resource System**: Access to workspace projects and files
- **Eclipse Integration**: Deep integration with Eclipse JDT, Maven (M2E), and debug frameworks
- **stdio Bridge**: Python bridge script (`mcp-bridge.py`) for Claude Code integration

### Claude Code Integration

Claude Code doesn't support raw TCP. The `mcp-bridge.py` script bridges stdio to TCP:

```bash
# Register with Claude Code:
claude mcp add --transport stdio EclipseMCP -- python3 /path/to/eclipse-mcp/mcp-bridge.py
```

The bridge connects to `localhost:8099` and forwards messages bidirectionally. Eclipse must be running with the plugin installed when the session starts. When Eclipse restarts later, the bridge reconnects by itself; calls made meanwhile are answered with an error.

## Building

This project uses Eclipse Tycho. Java 21 is required.

```bash
export JAVA_HOME=/usr/lib/jvm/temurin-21-jdk-amd64/
mvn clean install
```

## Installation

### From Update Site
1. In Eclipse, go to Help > Install New Software
2. Add the update site URL (built in `com.eclipse.mcp.updatesite/target/repository`)
3. Select "MCP (Model Context Protocol)" category
4. Install and restart Eclipse

### Manual Installation
1. Copy the built JAR from `com.eclipse.mcp.server/target/` to Eclipse's `dropins` folder
2. Restart Eclipse

## Configuration

Configure the MCP Server through Eclipse preferences:
- Go to Window > Preferences > MCP Server
- Enable/disable the server
- Configure server port (default: 8099)
- Set auto-start behavior

## Project Structure

```
eclipse-mcp/
├── com.eclipse.mcp.server/          # Main plugin bundle
│   ├── src/main/java/
│   │   └── com/eclipse/mcp/server/
│   │       ├── MCPServer.java       # TCP server, JSON-RPC routing
│   │       ├── handlers/            # MCP message handlers
│   │       ├── tools/               # Tool implementations (25 tools)
│   │       ├── protocol/            # MCP protocol classes
│   │       ├── startup/             # Eclipse startup integration
│   │       └── preferences/         # Preference pages
│   ├── META-INF/MANIFEST.MF         # OSGi bundle manifest
│   ├── plugin.xml                   # Eclipse plugin configuration
│   └── build.properties             # Build configuration
├── com.eclipse.mcp.feature/         # Eclipse feature definition
├── com.eclipse.mcp.updatesite/      # P2 update site
├── mcp-bridge.py                    # stdio-to-TCP bridge for Claude Code
└── pom.xml                          # Parent Maven POM
```

## Adding New Tools

1. Implement the `Tool` interface in `com.eclipse.mcp.server.tools`
2. Use `PlatformUI.getWorkbench().getDisplay().syncCall()` only for code that needs the UI thread (editing tools, refactorings, SWT). Resource, search and launch APIs run on the request thread: a tool that waits on the UI thread blocks every other session and Eclipse's own UI
3. Register the tool in `ToolsCallHandler.registerTools()`
4. Add JSON Schema definition in `ToolsListHandler.handle()`

## Requirements

- Eclipse 2024-12 or later
- Java 21 or later
- Maven projects require M2E plugin
- Jackson OSGi bundles (typically included in Eclipse IDE packages)

## License

Eclipse Public License v2.0
