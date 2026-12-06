package com.eclipse.mcp.server.tools;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.debug.core.DebugEvent;
import org.eclipse.debug.core.DebugException;
import org.eclipse.debug.core.ILaunch;
import org.eclipse.debug.core.model.IStackFrame;
import org.eclipse.debug.core.model.IVariable;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.dom.Message;
import org.eclipse.jdt.debug.core.IJavaArray;
import org.eclipse.jdt.debug.core.IJavaBreakpoint;
import org.eclipse.jdt.debug.core.IJavaBreakpointListener;
import org.eclipse.jdt.debug.core.IJavaClassType;
import org.eclipse.jdt.debug.core.IJavaDebugTarget;
import org.eclipse.jdt.debug.core.IJavaExceptionBreakpoint;
import org.eclipse.jdt.debug.core.IJavaExceptionBreakpoint.SuspendOnRecurrenceStrategy;
import org.eclipse.jdt.debug.core.IJavaLineBreakpoint;
import org.eclipse.jdt.debug.core.IJavaObject;
import org.eclipse.jdt.debug.core.IJavaPrimitiveValue;
import org.eclipse.jdt.debug.core.IJavaStackFrame;
import org.eclipse.jdt.debug.core.IJavaThread;
import org.eclipse.jdt.debug.core.IJavaType;
import org.eclipse.jdt.debug.core.IJavaValue;
import org.eclipse.jdt.debug.core.IJavaVariable;
import org.eclipse.jdt.debug.core.JDIDebugModel;
import org.eclipse.jdt.debug.eval.EvaluationManager;
import org.eclipse.jdt.debug.eval.IAstEvaluationEngine;
import org.eclipse.jdt.debug.eval.IEvaluationResult;
import org.eclipse.jdt.launching.JavaRuntime;

/**
 * Breakpoints that record what they see and let the program run on: the tools
 * {@code add_breakpoint}, {@code get_breakpoint_hits} and {@code remove_breakpoints}.
 *
 * <p>Several Claude sessions and the developer share one Eclipse, so such a breakpoint must not
 * get in anybody's way. It is not registered with the breakpoint manager (it does not show in
 * the Breakpoints view and no other launch gets it) but installed directly in the debug targets
 * of one launch configuration, and a hit never suspends the thread: the listener records the
 * stack, the variables and the requested expressions and votes {@code DONT_SUSPEND}.</p>
 *
 * <p>Recording a value never calls a method of the program, since a {@code toString()} can change
 * the state under observation (it loads a Hibernate proxy). What has to be called is written as
 * an expression by the caller.</p>
 */
public final class CaptureBreakpoints implements IJavaBreakpointListener {

    private static final int DEFAULT_MAX_HITS = 5;
    private static final int MAX_MAX_HITS = 50;
    private static final int MAX_WAIT_SECONDS = 100;
    private static final int MAX_FRAMES = 15;
    private static final int MAX_FIELDS = 40;
    private static final int MAX_VALUE_LENGTH = 200;
    private static final int EVALUATION_TIMEOUT_SECONDS = 10;

    private static final Set<String> BOXED_TYPES = Set.of("java.lang.Boolean", "java.lang.Byte", "java.lang.Character",
            "java.lang.Short", "java.lang.Integer", "java.lang.Long", "java.lang.Float", "java.lang.Double");
    private static final DateTimeFormatter HIT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    /** One capture breakpoint and what it records at a hit. */
    private record Capture(String configurationName, String location, IJavaBreakpoint breakpoint,
            List<IJavaDebugTarget> targets, IJavaProject project, String condition, List<String> expressions,
            int maxHits, AtomicInteger hits) {
    }

    private static final Map<IJavaBreakpoint, Capture> CAPTURES = new ConcurrentHashMap<>();
    /** The recorded hits that {@code get_breakpoint_hits} has not returned yet, by configuration name. */
    private static final Map<String, BlockingQueue<Map<String, Object>>> HITS = new ConcurrentHashMap<>();

    static {
        JDIDebugModel.addJavaBreakpointListener(new CaptureBreakpoints());
    }

    private CaptureBreakpoints() {
    }

    /**
     * Tool {@code add_breakpoint}: installs a line or exception breakpoint in the running debug
     * launches of one configuration.
     *
     * @param arguments {@code configurationName}, then {@code typeName} with {@code line} or
     *                  {@code exception}, and the optional {@code condition}, {@code expressions}
     *                  and {@code maxHits}
     * @return the breakpoint's location and whether it is installed already
     * @throws Exception if no debug launch of that configuration runs or the type is unknown
     */
    public static Object add(Map<String, Object> arguments) throws Exception {
        String configurationName = requiredString(arguments, "configurationName");
        String typeName = optionalString(arguments, "typeName");
        Integer line = arguments.get("line") instanceof Number number ? number.intValue() : null;
        String exception = optionalString(arguments, "exception");
        if ((exception == null) == (typeName == null || line == null)) {
            throw new IllegalArgumentException("Give either typeName and line, or exception");
        }
        String condition = optionalString(arguments, "condition");
        List<String> expressions = arguments.get("expressions") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();
        int maxHits = arguments.get("maxHits") instanceof Number number
                ? Math.max(1, Math.min(MAX_MAX_HITS, number.intValue()))
                : DEFAULT_MAX_HITS;

        List<ILaunch> launches = JavaLaunches.running().stream()
                .filter(launch -> configurationName.equals(JavaLaunches.configurationName(launch)))
                .toList();
        List<IJavaDebugTarget> targets = launches.stream()
                .map(ILaunch::getDebugTarget)
                .filter(IJavaDebugTarget.class::isInstance)
                .map(IJavaDebugTarget.class::cast)
                .toList();
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("No running debug launch named '" + configurationName
                    + "'. A breakpoint needs a launch in debug mode (debug_relaunch).");
        }

        // the launch's project sees the whole classpath of the application: types are looked up
        // and expressions are compiled there
        IJavaProject project = JavaRuntime.getJavaProject(launches.get(0).getLaunchConfiguration());
        if (project == null) {
            throw new IllegalArgumentException("Launch configuration '" + configurationName + "' names no Java project");
        }
        String breakpointType = exception != null ? exception : typeName;
        if (project.findType(breakpointType) == null) {
            throw new IllegalArgumentException(
                    "Type '" + breakpointType + "' is not on the classpath of project " + project.getElementName());
        }

        // unregistered, on the workspace root: invisible in the Breakpoints view and in editors
        IResource root = ResourcesPlugin.getWorkspace().getRoot();
        IJavaBreakpoint breakpoint;
        if (exception != null) {
            IJavaExceptionBreakpoint exceptionBreakpoint = JDIDebugModel.createExceptionBreakpoint(root, exception,
                    true, true, false, false, new HashMap<>());
            // left unconfigured, JDT's debug UI opens a modal "Repeated exception occurrence" dialog
            // and holds the thread when an exception instance is seen a second time (a rethrow)
            exceptionBreakpoint.setSuspendOnRecurrenceStrategy(SuspendOnRecurrenceStrategy.SKIP_RECURRENCES);
            breakpoint = exceptionBreakpoint;
        } else {
            breakpoint = JDIDebugModel.createLineBreakpoint(root, typeName, line, -1, -1, 0, false, new HashMap<>());
        }
        String location = exception != null ? "exception " + exception : typeName + ":" + line;
        Capture capture = new Capture(configurationName, location, breakpoint, targets, project, condition,
                expressions, maxHits, new AtomicInteger());
        CAPTURES.put(breakpoint, capture);
        for (IJavaDebugTarget target : targets) {
            target.breakpointAdded(breakpoint);
        }

        Map<String, Object> result = describe(capture);
        result.put("status", "added");
        if (Boolean.FALSE.equals(result.get("installed"))) {
            result.put("note", "Not installed yet: the class is not loaded, or the line holds no code. "
                    + "It installs by itself when the class loads.");
        }
        return result;
    }

    /**
     * Tool {@code get_breakpoint_hits}: returns the hits recorded since the last call, waiting for
     * the first one if asked to.
     *
     * @param arguments {@code configurationName} and the optional {@code waitSeconds}
     * @return the configuration's breakpoints and the new hits
     * @throws InterruptedException if the wait is interrupted
     */
    public static Object hits(Map<String, Object> arguments) throws InterruptedException {
        String configurationName = requiredString(arguments, "configurationName");
        int waitSeconds = arguments.get("waitSeconds") instanceof Number number
                ? Math.max(0, Math.min(MAX_WAIT_SECONDS, number.intValue()))
                : 0;

        BlockingQueue<Map<String, Object>> queue = hitsOf(configurationName);
        List<Map<String, Object>> hits = new ArrayList<>();
        Map<String, Object> first = queue.poll(waitSeconds, TimeUnit.SECONDS);
        if (first != null) {
            hits.add(first);
            queue.drainTo(hits);
        }

        List<Map<String, Object>> breakpoints = new ArrayList<>();
        for (Capture capture : CAPTURES.values()) {
            if (!capture.configurationName().equals(configurationName)) {
                continue;
            }
            if (capture.targets().stream().allMatch(IJavaDebugTarget::isTerminated)) {
                delete(capture);
            } else {
                breakpoints.add(describe(capture));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("breakpoints", breakpoints);
        result.put("hits", hits);
        return result;
    }

    /**
     * Tool {@code remove_breakpoints}: removes the capture breakpoints of one configuration and
     * drops its hits that were not fetched.
     *
     * @param arguments {@code configurationName}
     * @return the number of removed breakpoints
     */
    public static Object remove(Map<String, Object> arguments) {
        String configurationName = requiredString(arguments, "configurationName");
        int removed = 0;
        for (Capture capture : CAPTURES.values()) {
            if (capture.configurationName().equals(configurationName)) {
                delete(capture);
                removed++;
            }
        }
        HITS.remove(configurationName);
        return Map.of("status", "removed", "removedCount", removed);
    }

    /**
     * Records a hit of one of our breakpoints. Whatever happens, the thread goes on: a capture
     * that fails is recorded as an error instead.
     */
    @Override
    public int breakpointHit(IJavaThread thread, IJavaBreakpoint breakpoint) {
        Capture capture = CAPTURES.get(breakpoint);
        if (capture == null) {
            return DONT_CARE;
        }
        try {
            Map<String, Object> hit = record(capture, thread);
            if (hit != null) {
                hitsOf(capture.configurationName()).add(hit);
                if (capture.hits().incrementAndGet() >= capture.maxHits()) {
                    uninstall(capture);
                }
            }
        } catch (Exception | LinkageError e) {
            hitsOf(capture.configurationName()).add(Map.of("breakpoint", capture.location(), "error", e.toString()));
            if (capture.hits().incrementAndGet() >= capture.maxHits()) {
                uninstall(capture);
            }
        }
        return DONT_SUSPEND;
    }

    /**
     * @return the recorded hit, or {@code null} when the breakpoint's condition is false
     */
    private static Map<String, Object> record(Capture capture, IJavaThread thread) throws CoreException {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("breakpoint", capture.location());
        hit.put("time", LocalTime.now().format(HIT_TIME));
        hit.put("thread", thread.getName());
        if (capture.breakpoint() instanceof IJavaExceptionBreakpoint exceptionBreakpoint) {
            hit.put("exception", exceptionBreakpoint.getExceptionTypeName());
        }

        IAstEvaluationEngine engine = capture.condition() == null && capture.expressions().isEmpty()
                ? null
                : EvaluationManager.newAstEvaluationEngine(capture.project(), (IJavaDebugTarget) thread.getDebugTarget());
        try {
            // evaluated here, not as the breakpoint's own condition: JDT suspends the thread when
            // a condition does not compile or throws
            if (capture.condition() != null) {
                String met = evaluate(engine, thread, capture.condition());
                if ("false".equals(met)) {
                    return null;
                }
                if (!"true".equals(met)) {
                    hit.put("condition", met);
                }
            }

            IStackFrame[] frames = thread.getStackFrames();
            List<String> stack = new ArrayList<>();
            for (int i = 0; i < frames.length && i < MAX_FRAMES; i++) {
                IJavaStackFrame frame = (IJavaStackFrame) frames[i];
                stack.add(frame.getDeclaringTypeName() + "." + frame.getMethodName() + ":" + frame.getLineNumber());
            }
            if (frames.length > MAX_FRAMES) {
                stack.add("… " + (frames.length - MAX_FRAMES) + " more frames");
            }
            hit.put("stack", stack);

            if (frames.length > 0) {
                IJavaStackFrame top = (IJavaStackFrame) frames[0];
                try {
                    hit.put("variables", values(top.getLocalVariables()));
                } catch (DebugException e) {
                    // a class compiled without debug information
                    hit.put("variables", "not available: " + e.getStatus().getMessage());
                }
                IJavaObject thisObject = top.getThis();
                if (thisObject != null) {
                    hit.put("this", values(thisObject.getVariables()));
                }
            }

            if (!capture.expressions().isEmpty()) {
                Map<String, Object> results = new LinkedHashMap<>();
                for (String expression : capture.expressions()) {
                    results.put(expression, evaluate(engine, thread, expression));
                }
                hit.put("expressions", results);
            }
            return hit;
        } finally {
            if (engine != null) {
                engine.dispose();
            }
        }
    }

    /**
     * Evaluates an expression in the top frame of the thread, as JDT does for a breakpoint
     * condition.
     *
     * @return the rendered value, or a text that starts with {@code error:}
     */
    private static String evaluate(IAstEvaluationEngine engine, IJavaThread thread, String expression)
            throws DebugException {
        CompletableFuture<IEvaluationResult> done = new CompletableFuture<>();
        // the frame is fetched anew: an evaluation resumes and suspends the thread
        engine.evaluate(expression, (IJavaStackFrame) thread.getTopStackFrame(), done::complete,
                DebugEvent.EVALUATION_IMPLICIT, false);
        IEvaluationResult result;
        try {
            try {
                result = done.get(EVALUATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                thread.terminateEvaluation();
                done.get(EVALUATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                return "error: no result within " + EVALUATION_TIMEOUT_SECONDS + " s";
            }
        } catch (Exception e) {
            return "error: " + e;
        }
        if (result.hasErrors()) {
            DebugException exception = result.getException();
            if (exception != null) {
                Throwable cause = exception.getStatus().getException();
                return "error: " + exception.getStatus().getMessage() + (cause != null ? " (" + cause + ")" : "");
            }
            List<String> messages = new ArrayList<>();
            for (Message message : result.getErrors()) {
                messages.add(message.getMessage());
            }
            return "error: " + String.join("; ", messages);
        }
        return render(result.getValue());
    }

    private static Map<String, Object> values(IVariable[] variables) throws DebugException {
        Map<String, Object> values = new LinkedHashMap<>();
        int skipped = 0;
        for (IVariable variable : variables) {
            // constants and other static fields say nothing about this object and would fill the list
            if (variable instanceof IJavaVariable javaVariable && javaVariable.isStatic()) {
                continue;
            }
            if (values.size() < MAX_FIELDS) {
                values.put(variable.getName(), render((IJavaValue) variable.getValue()));
            } else {
                skipped++;
            }
        }
        if (skipped > 0) {
            values.put("…", skipped + " more");
        }
        return values;
    }

    /**
     * Renders a value without calling a method of the program: primitives, strings, boxed values
     * and enum constants by value, any other object by its type and id.
     */
    private static String render(IJavaValue value) throws DebugException {
        String text;
        if (value == null || value.isNull()) {
            text = "null";
        } else if (value instanceof IJavaPrimitiveValue) {
            text = value.getValueString();
        } else if (value instanceof IJavaArray array) {
            text = value.getReferenceTypeName() + " (length=" + array.getLength() + ")";
        } else if (value instanceof IJavaObject object) {
            String typeName = value.getReferenceTypeName();
            IJavaType type = value.getJavaType();
            if ("java.lang.String".equals(typeName)) {
                text = '"' + value.getValueString() + '"';
            } else if (BOXED_TYPES.contains(typeName)) {
                text = object.getField("value", false).getValue().getValueString();
            } else if (type instanceof IJavaClassType classType && classType.isEnum()) {
                text = typeName + "." + object.getField("name", false).getValue().getValueString();
            } else {
                text = typeName + " (id=" + object.getUniqueId() + ")";
            }
        } else {
            text = value.getValueString();
        }
        return text.length() <= MAX_VALUE_LENGTH
                ? text
                : text.substring(0, MAX_VALUE_LENGTH) + "… (" + (text.length() - MAX_VALUE_LENGTH) + " more characters)";
    }

    private static Map<String, Object> describe(Capture capture) {
        Map<String, Object> description = new LinkedHashMap<>();
        description.put("breakpoint", capture.location());
        try {
            description.put("installed", capture.breakpoint().isInstalled());
        } catch (CoreException e) {
            description.put("installed", false);
        }
        description.put("hits", capture.hits().get());
        description.put("maxHits", capture.maxHits());
        return description;
    }

    /** Takes the breakpoint out of its debug targets; it stays listed until it is removed. */
    private static void uninstall(Capture capture) {
        for (IJavaDebugTarget target : capture.targets()) {
            if (!target.isTerminated()) {
                target.breakpointRemoved(capture.breakpoint(), null);
            }
        }
    }

    private static void delete(Capture capture) {
        uninstall(capture);
        CAPTURES.remove(capture.breakpoint());
        try {
            capture.breakpoint().delete();
        } catch (CoreException e) {
            // only the marker stays; Eclipse drops unregistered breakpoint markers at its next start
        }
    }

    private static BlockingQueue<Map<String, Object>> hitsOf(String configurationName) {
        return HITS.computeIfAbsent(configurationName, name -> new LinkedBlockingQueue<>());
    }

    private static String requiredString(Map<String, Object> arguments, String key) {
        String value = optionalString(arguments, key);
        if (value == null) {
            throw new IllegalArgumentException(key + " is required");
        }
        return value;
    }

    private static String optionalString(Map<String, Object> arguments, String key) {
        return arguments.get(key) instanceof String string && !string.isBlank() ? string.strip() : null;
    }

    @Override
    public void addingBreakpoint(IJavaDebugTarget target, IJavaBreakpoint breakpoint) {
    }

    @Override
    public int installingBreakpoint(IJavaDebugTarget target, IJavaBreakpoint breakpoint, IJavaType type) {
        return DONT_CARE;
    }

    @Override
    public void breakpointInstalled(IJavaDebugTarget target, IJavaBreakpoint breakpoint) {
    }

    @Override
    public void breakpointRemoved(IJavaDebugTarget target, IJavaBreakpoint breakpoint) {
    }

    @Override
    public void breakpointHasRuntimeException(IJavaLineBreakpoint breakpoint, DebugException exception) {
    }

    @Override
    public void breakpointHasCompilationErrors(IJavaLineBreakpoint breakpoint, Message[] errors) {
    }
}
