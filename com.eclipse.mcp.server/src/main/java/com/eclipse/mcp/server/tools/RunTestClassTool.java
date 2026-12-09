package com.eclipse.mcp.server.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.debug.core.DebugPlugin;
import org.eclipse.debug.core.ILaunch;
import org.eclipse.debug.core.ILaunchConfigurationWorkingCopy;
import org.eclipse.debug.core.ILaunchManager;
import org.eclipse.debug.core.model.IProcess;
import org.eclipse.debug.ui.IDebugUIConstants;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.internal.junit.util.JUnitStubUtility;
import org.eclipse.jdt.junit.JUnitCore;
import org.eclipse.jdt.junit.TestRunListener;
import org.eclipse.jdt.junit.model.ITestCaseElement;
import org.eclipse.jdt.junit.model.ITestElement;
import org.eclipse.jdt.junit.model.ITestElement.FailureTrace;
import org.eclipse.jdt.junit.model.ITestElement.Result;
import org.eclipse.jdt.junit.model.ITestRunSession;
import org.eclipse.jdt.launching.IJavaLaunchConfigurationConstants;

/**
 * Launches a single JUnit test class (optionally a single method) in the Eclipse JUnit runner
 * and blocks until the session finishes, returning per-test outcomes.
 *
 * <p>Always runs tests using Eclipse JDT's JUnit 6 loader
 * ({@code org.eclipse.jdt.junit.loader.junit6}). Since Eclipse JDT 3.14, JUnit 5 and JUnit 6
 * have distinct loaders, and each loader's pre-launch check requires that specific major
 * version on the project's build path — using the JUnit 5 loader against a JUnit 6 project
 * (or vice versa) fails with "Cannot find Testable on project build path." This tool is pinned
 * to JUnit 6 because that is the supported version in this workspace.</p>
 *
 * <p>Unlike {@link RunTestsTool}, this tool sets the class FQN via
 * {@link IJavaLaunchConfigurationConstants#ATTR_MAIN_TYPE_NAME} and uses
 * {@code org.eclipse.jdt.junit.TESTNAME} only for the optional method name — matching what
 * JDT's own JUnit launch shortcut produces.</p>
 *
 * <p>Test outcomes are captured via {@link JUnitCore#addTestRunListener(TestRunListener)}.
 * The listener filters events by {@link ITestRunSession#getTestRunName()} (which JDT sets to
 * the launch config name) so JUnit sessions started from the Eclipse UI don't bleed into the
 * result.</p>
 *
 * <p>The call always answers with a cause: it refreshes and builds the project first (so the
 * run sees the sources on disk), returns as soon as the test JVM is gone, ends the JVM at the
 * timeout, and points to the console log of the run.</p>
 */
public class RunTestClassTool implements Tool {

	private static final int DEFAULT_TIMEOUT_SECONDS = 300;

	private static final String STATUS_COMPLETED = "completed";
	private static final String STATUS_TIMEOUT = "timeout";
	private static final String STATUS_JVM_EXITED = "jvm_exited";

	private static final String JUNIT_LAUNCH_TYPE = "org.eclipse.jdt.junit.launchconfig";
	private static final String ATTR_CONTAINER = "org.eclipse.jdt.junit.CONTAINER";
	private static final String ATTR_TEST_KIND = "org.eclipse.jdt.junit.TEST_KIND";
	private static final String ATTR_TESTNAME = "org.eclipse.jdt.junit.TESTNAME";
	private static final String ATTR_KEEPRUNNING = "org.eclipse.jdt.junit.KEEPRUNNING_ATTR";

	/**
	 * Eclipse JDT's JUnit 6 loader id (added in JDT 3.14). Eclipse keeps separate loaders for
	 * JUnit 5 and JUnit 6 — each loader's pre-launch check rejects mismatched JUnit versions
	 * (e.g. the junit5 loader insists on JUnit major=5, the junit6 loader insists on major=6).
	 * This tool is pinned to JUnit 6.
	 */
	private static final String LOADER_JUNIT6 = "org.eclipse.jdt.junit.loader.junit6";

	/**
	 * Refreshes and builds the project, launches the JUnit configuration and waits until the
	 * session finishes, the test JVM ends or the timeout fires.
	 *
	 * @param arguments {@code projectName}, {@code className}, and the optional {@code testMethod},
	 *                  {@code vmArguments}, {@code environment} and {@code timeoutSeconds}
	 * @return the outcome, the counts, the tests that did not pass and the console log file
	 * @throws Exception if the class or method does not exist or the launch cannot be started
	 */
	@Override
	public Object execute(Map<String, Object> arguments) throws Exception {
		String projectName = (String) arguments.get("projectName");
		String className = (String) arguments.get("className");
		String testMethod = (String) arguments.get("testMethod");

		if (projectName == null || projectName.trim().isEmpty()) {
			throw new IllegalArgumentException("projectName is required");
		}
		if (className == null || className.trim().isEmpty()) {
			throw new IllegalArgumentException("className is required");
		}
		if (testMethod != null && testMethod.isBlank()) {
			testMethod = null;
		}
		DebugRelaunchTool.RunOverrides overrides = DebugRelaunchTool.RunOverrides.from(arguments);
		int timeoutSeconds = arguments.get("timeoutSeconds") instanceof Number number
				? number.intValue()
				: DEFAULT_TIMEOUT_SECONDS;

		String configName = "MCP-RunTestClass-" + projectName + "-" + className
				+ (testMethod != null ? "-" + testMethod : "");

		IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(projectName);
		if (!project.exists() || !project.isOpen()) {
			throw new IllegalArgumentException("Project not found or not open: " + projectName);
		}
		// the run must see the sources on disk, also when the caller did not refresh
		project.refreshLocal(IResource.DEPTH_INFINITE, new NullProgressMonitor());
		RefreshWorkspaceTool.build();

		Path logFile = LaunchLogs.testLogFile(configName);
		ILaunchConfigurationWorkingCopy config = configuration(project, className, testMethod, configName);
		config.setAttribute(IDebugUIConstants.ATTR_CAPTURE_IN_FILE, logFile.toString());
		config.setAttribute(IDebugUIConstants.ATTR_APPEND_TO_FILE, false);
		overrides.applyTo(config);

		ResultCollector collector = new ResultCollector(configName);
		JUnitCore.addTestRunListener(collector);
		try {
			// launched unsaved: a saved configuration per class and method fills the launch history
			ILaunch launch = config.launch(ILaunchManager.RUN_MODE, new NullProgressMonitor());
			String status = await(collector, launch, timeoutSeconds);
			// JDT also finishes the session of a JVM that dies in the middle of it (System.exit, a kill)
			if (STATUS_COMPLETED.equals(status) && collector.sessionResult == Result.UNDEFINED) {
				status = STATUS_JVM_EXITED;
			}

			Map<String, Object> result = new LinkedHashMap<>();
			result.put("configurationName", configName);
			result.put("projectName", projectName);
			result.put("className", className);
			result.put("testMethod", testMethod);
			result.put("testKind", LOADER_JUNIT6);
			result.put("launchMode", ILaunchManager.RUN_MODE);
			result.put("status", status);
			result.put("outcome", switch (status) {
			case STATUS_COMPLETED -> String.valueOf(collector.sessionResult);
			case STATUS_TIMEOUT -> "TIMEOUT";
			default -> "JVM_EXITED";
			});
			int passed = collector.count(Result.OK);
			int failed = collector.count(Result.FAILURE);
			int errored = collector.count(Result.ERROR);
			int ignored = collector.count(Result.IGNORED);
			result.put("passed", passed);
			result.put("failed", failed);
			result.put("errored", errored);
			result.put("ignored", ignored);
			result.put("total", passed + failed + errored + ignored);
			result.put("elapsedMillis", collector.elapsedMillis());
			result.put("tests", new ArrayList<>(collector.notPassed));
			result.put("logFile", logFile.toString());
			if (STATUS_TIMEOUT.equals(status)) {
				result.put("timeoutSeconds", timeoutSeconds);
			}
			if (STATUS_JVM_EXITED.equals(status)) {
				for (int i = 0; i < 20 && !launch.isTerminated(); i++) {
					Thread.sleep(250);
				}
				for (IProcess process : launch.getProcesses()) {
					if (process.isTerminated()) {
						result.put("exitValue", process.getExitValue());
					}
				}
			}
			if (!STATUS_COMPLETED.equals(status) || passed + failed + errored + ignored == 0) {
				result.put("logTail", LaunchLogs.tail(logFile, 40));
			}
			return result;
		} finally {
			JUnitCore.removeTestRunListener(collector);
		}

	}

	/**
	 * Waits for the test session to finish. The session's own events are not enough: a JVM that
	 * dies before the test runner connects never starts a session.
	 *
	 * @return {@link #STATUS_COMPLETED}, {@link #STATUS_JVM_EXITED} when the JVM ended without a
	 *         finished session, or {@link #STATUS_TIMEOUT} after ending the JVM
	 */
	private static String await(ResultCollector collector, ILaunch launch, int timeoutSeconds) throws Exception {
		long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
		while (!collector.latch.await(250, TimeUnit.MILLISECONDS)) {
			if (launch.isTerminated()) {
				// the session's last event may still be on its way
				return collector.latch.await(2, TimeUnit.SECONDS) ? STATUS_COMPLETED : STATUS_JVM_EXITED;
			}
			if (System.currentTimeMillis() > deadline) {
				JavaLaunches.terminate(List.of(launch));
				return STATUS_TIMEOUT;
			}
		}
		return STATUS_COMPLETED;
	}

	/**
	 * Builds the unsaved JUnit launch configuration for the class, pinned to the JUnit 6 loader.
	 */
	private static ILaunchConfigurationWorkingCopy configuration(IProject project, String className,
			String testMethod, String configName) throws CoreException {
		IJavaProject javaProject = JavaCore.create(project);
		if (!javaProject.exists()) {
			throw new IllegalArgumentException("Not a Java project: " + project.getName());
		}

		IType type = javaProject.findType(className);
		if (type == null) {
			throw new IllegalArgumentException(
					"Type '" + className + "' not found in project " + project.getName());
		}

		ILaunchConfigurationWorkingCopy config = DebugPlugin.getDefault().getLaunchManager()
				.getLaunchConfigurationType(JUNIT_LAUNCH_TYPE)
				.newInstance(null, configName);

		config.setAttribute(IJavaLaunchConfigurationConstants.ATTR_PROJECT_NAME, project.getName());
		config.setAttribute(IJavaLaunchConfigurationConstants.ATTR_MAIN_TYPE_NAME, className);
		config.setAttribute(ATTR_CONTAINER, "");
		config.setAttribute(ATTR_TEST_KIND, LOADER_JUNIT6);
		config.setAttribute(ATTR_KEEPRUNNING, false);
		// as the Maven build runs tests; the caller's vmArguments come after, so a -da there wins
		config.setAttribute(IJavaLaunchConfigurationConstants.ATTR_VM_ARGUMENTS, "-ea");
		if (testMethod != null) {
			config.setAttribute(ATTR_TESTNAME, testName(type, testMethod));
		}
		return config;
	}

	/**
	 * Returns the test name JUnit needs for a method: its name, followed by the parameter types
	 * when it has parameters (as JDT's own launch shortcut does). A name without them finds no
	 * test, and the launch would then run nothing.
	 *
	 * @throws IllegalArgumentException if neither the class nor a supertype declares the method
	 */
	private static String testName(IType type, String testMethod) throws CoreException {
		List<IType> types = new ArrayList<>();
		types.add(type);
		types.addAll(Arrays.asList(type.newSupertypeHierarchy(new NullProgressMonitor()).getAllSupertypes(type)));
		for (IType candidate : types) {
			for (IMethod method : candidate.getMethods()) {
				if (method.getElementName().equals(testMethod)) {
					return method.getNumberOfParameters() == 0
							? testMethod
							: testMethod + JUnitStubUtility.getParameterTypes(method, false);
				}
			}
		}
		throw new IllegalArgumentException(
				"No method '" + testMethod + "' in " + type.getFullyQualifiedName() + " or its supertypes");
	}

	private static String capped(String text, int maxLength) {
		return text.length() <= maxLength
				? text
				: text.substring(0, maxLength) + "… (" + (text.length() - maxLength) + " more characters)";
	}

	/**
	 * Captures test outcomes for one specific JUnit launch configuration. Filters incoming
	 * session/test events by {@link ITestRunSession#getTestRunName()} — which JDT sets to the
	 * launch config name — so unrelated sessions are ignored.
	 */
	private static final class ResultCollector extends TestRunListener {

		private final String configName;
		final CountDownLatch latch = new CountDownLatch(1);
		/** The tests that did not pass; a passed test is only counted. */
		final List<Map<String, Object>> notPassed = new CopyOnWriteArrayList<>();
		private final Map<Result, Integer> counts = new ConcurrentHashMap<>();
		volatile Result sessionResult;
		volatile long startedAt;
		volatile long finishedAt;
		volatile ITestRunSession ownSession;

		ResultCollector(String configName) {
			this.configName = configName;
		}

		int count(Result result) {
			return counts.getOrDefault(result, 0);
		}

		private boolean isOurs(ITestRunSession session) {
			if (session == null) {
				return false;
			}
			if (ownSession != null) {
				return session == ownSession;
			}
			return configName.equals(session.getTestRunName());
		}

		@Override
		public void sessionStarted(ITestRunSession session) {
			if (isOurs(session)) {
				ownSession = session;
				startedAt = System.currentTimeMillis();
			}
		}

		@Override
		public void testCaseFinished(ITestCaseElement test) {
			if (test == null || ownSession == null) {
				return;
			}
			if (rootSession(test) != ownSession) {
				return;
			}

			Result testResult = test.getTestResult(false);
			counts.merge(testResult, 1, Integer::sum);
			if (testResult == Result.OK) {
				return;
			}

			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("className", test.getTestClassName());
			entry.put("methodName", test.getTestMethodName());
			entry.put("result", String.valueOf(testResult));
			FailureTrace trace = test.getFailureTrace();
			if (trace != null) {
				// an assertion on page markup can carry hundreds of kilobytes
				if (trace.getTrace() != null) {
					entry.put("trace", capped(trace.getTrace(), 4000));
				}
				if (trace.getExpected() != null) {
					entry.put("expected", capped(trace.getExpected(), 1000));
				}
				if (trace.getActual() != null) {
					entry.put("actual", capped(trace.getActual(), 1000));
				}
			}
			notPassed.add(entry);
		}

		@Override
		public void sessionFinished(ITestRunSession session) {
			if (session == ownSession) {
				finishedAt = System.currentTimeMillis();
				sessionResult = session.getTestResult(true);
				latch.countDown();
			}
		}

		private static ITestRunSession rootSession(ITestElement element) {
			ITestElement current = element;
			while (current != null && !(current instanceof ITestRunSession)) {
				current = current.getParentContainer();
			}
			return (ITestRunSession) current;
		}

		long elapsedMillis() {
			if (startedAt == 0) {
				return 0;
			}
			long end = finishedAt > 0 ? finishedAt : System.currentTimeMillis();
			return end - startedAt;
		}
	}
}
