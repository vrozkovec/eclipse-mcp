package com.eclipse.mcp.server.tools;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.debug.core.ILaunch;

/**
 * Writes a thread dump of the running launches of one configuration: what every thread does,
 * which locks it holds and waits for, and any deadlock. Answers "why does it hang" for an
 * application or a JUnit run, in run or debug mode, without suspending anything.
 *
 * <p>Runs {@code jcmd <pid> Thread.print -l} on the machine Eclipse runs on, which is where the
 * launched JVMs live.</p>
 */
public class ThreadDumpTool implements Tool {

    private static final int JCMD_TIMEOUT_SECONDS = 30;

    @Override
    public Object execute(Map<String, Object> arguments) throws Exception {
        if (!(arguments.get("configurationName") instanceof String configurationName) || configurationName.isBlank()) {
            throw new IllegalArgumentException("configurationName is required");
        }
        List<ILaunch> launches = JavaLaunches.running().stream()
                .filter(launch -> configurationName.equals(JavaLaunches.configurationName(launch)))
                .toList();
        if (launches.isEmpty()) {
            throw new IllegalArgumentException("No running launch named '" + configurationName + "'");
        }

        List<Map<String, Object>> dumps = new ArrayList<>();
        for (ILaunch launch : launches) {
            Long pid = JavaLaunches.processId(launch);
            if (pid == null) {
                continue; // a remote debug session has no local process
            }
            dumps.add(dump(configurationName, pid));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("configurationName", configurationName);
        result.put("dumps", dumps);
        return result;
    }

    private static Map<String, Object> dump(String configurationName, long pid) throws Exception {
        // named like a launch log, so the pruning of launch logs covers the dumps too
        Path file = LaunchLogs.newLogFile(configurationName + "-threads");
        Process jcmd = new ProcessBuilder(jcmdFor(pid).toString(), String.valueOf(pid), "Thread.print", "-l")
                .redirectErrorStream(true)
                .redirectOutput(file.toFile())
                .start();
        if (!jcmd.waitFor(JCMD_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            jcmd.destroyForcibly();
            throw new IllegalStateException(
                    "jcmd did not answer within " + JCMD_TIMEOUT_SECONDS + " s for process " + pid + "; see " + file);
        }

        List<String> lines = Files.readAllLines(file);
        Map<String, Object> dump = new LinkedHashMap<>();
        dump.put("pid", pid);
        dump.put("file", file.toString());
        if (jcmd.exitValue() != 0) {
            dump.put("error", lines.subList(0, Math.min(10, lines.size())));
            return dump;
        }
        dump.put("threadCount", lines.stream().filter(line -> line.startsWith("\"")).count());
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith("Found") && lines.get(i).contains("deadlock")) {
                dump.put("deadlock", lines.subList(i, Math.min(lines.size(), i + 80)));
                break;
            }
        }
        return dump;
    }

    /**
     * Returns the {@code jcmd} that belongs to the process's own JDK, which is the one sure to
     * understand that JVM; Eclipse's JDK is the fallback for a JVM started from a JRE.
     */
    private static Path jcmdFor(long pid) {
        return ProcessHandle.of(pid)
                .flatMap(process -> process.info().command())
                .map(java -> Path.of(java).resolveSibling("jcmd"))
                .filter(Files::isExecutable)
                .orElse(Path.of(System.getProperty("java.home"), "bin", "jcmd"));
    }
}
