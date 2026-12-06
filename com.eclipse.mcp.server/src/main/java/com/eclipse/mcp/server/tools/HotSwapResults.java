package com.eclipse.mcp.server.tools;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

import org.eclipse.debug.core.DebugException;
import org.eclipse.debug.core.ILaunch;
import org.eclipse.debug.core.model.IDebugTarget;
import org.eclipse.jdt.debug.core.IJavaDebugTarget;
import org.eclipse.jdt.debug.core.IJavaHotCodeReplaceListener;
import org.eclipse.jdt.debug.core.JDIDebugModel;

/**
 * Remembers how the last hot code replace of each debug launch ended, so
 * {@code list_running_applications} can say whether a saved change reached the running
 * application. Eclipse itself tells only its user, in a dialog.
 */
public final class HotSwapResults implements IJavaHotCodeReplaceListener {

    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Map<IDebugTarget, Map<String, Object>> LAST = Collections.synchronizedMap(new WeakHashMap<>());

    private HotSwapResults() {
    }

    /**
     * Starts listening; called once when the plugin starts.
     */
    public static void register() {
        JDIDebugModel.addHotCodeReplaceListener(new HotSwapResults());
    }

    /**
     * @param launch a launch
     * @return the result of its last hot code replace, or {@code null} if there was none
     */
    static Map<String, Object> of(ILaunch launch) {
        return launch.getDebugTarget() == null ? null : LAST.get(launch.getDebugTarget());
    }

    @Override
    public void hotCodeReplaceSucceeded(IJavaDebugTarget target) {
        remember(target, "succeeded", null);
    }

    @Override
    public void hotCodeReplaceFailed(IJavaDebugTarget target, DebugException exception) {
        remember(target, "failed", exception != null
                ? exception.getStatus().getMessage()
                : "the JVM cannot replace this change; the application runs the old code until it is relaunched");
    }

    @Override
    public void obsoleteMethods(IJavaDebugTarget target) {
        remember(target, "obsoleteMethods", "methods that are on a stack right now run their old code until they return");
    }

    private static void remember(IJavaDebugTarget target, String result, String message) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", LocalDateTime.now().format(AT));
        entry.put("result", result);
        if (message != null) {
            entry.put("message", message);
        }
        LAST.put(target, entry);
    }
}
