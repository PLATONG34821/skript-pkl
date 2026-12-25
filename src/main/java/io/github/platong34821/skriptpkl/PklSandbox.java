package io.github.platong34821.skriptpkl;

import org.pkl.core.Closeables;
import org.pkl.core.Evaluator;
import org.pkl.core.EvaluatorBuilder;
import org.pkl.core.ModuleSource;
import org.pkl.core.PModule;
import org.pkl.core.PklBugException;
import org.pkl.core.PklException;
import org.pkl.core.SecurityManager;
import org.pkl.core.SecurityManagerException;
import org.pkl.core.SecurityManagers;
import org.pkl.core.evaluatorSettings.PklEvaluatorSettings;
import org.pkl.core.module.ModuleKeyFactories;
import org.pkl.core.module.ModuleKeyFactory;
import org.pkl.core.module.ModulePathResolver;
import org.pkl.core.project.DeclaredDependencies;
import org.pkl.core.project.Project;
import org.pkl.core.resource.ResourceReader;
import org.pkl.core.resource.ResourceReaders;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Creates Pkl evaluators that stay inside the limits of config.yml.
 * A PklProject can add properties, environment variables and dependencies, but it cannot lift those limits.
 */
final class PklSandbox {

    private static final List<Pattern> LOCAL_MODULES = List.of(
            Pattern.compile("pkl:"),
            Pattern.compile("repl:"),
            Pattern.compile("file:"),
            Pattern.compile("modulepath:")
    );

    private static final List<Pattern> LOCAL_RESOURCES = List.of(
            Pattern.compile("prop:"),
            Pattern.compile("env:"),
            Pattern.compile("file:"),
            Pattern.compile("modulepath:")
    );

    private final Path baseDir;
    private final Logger logger;
    private final Set<String> loggedWarnings = ConcurrentHashMap.newKeySet();

    PklSandbox(Path baseDir, Logger logger) {
        this.baseDir = baseDir;
        this.logger = logger;
    }

    /**
     * Opens an evaluator for files of the given project, or of no project when {@code projectFile} is null.
     * The PklProject itself is evaluated here, under the same limits as every other file.
     */
    Session open(Path projectFile, PklConfig config, Map<String, String> properties, Map<String, String> environment) {
        Project project = projectFile == null ? null : Project.loadFromPath(
                projectFile,
                config.allowNetworkImports()
                        ? securityManager(SecurityManagers.defaultAllowedModules, SecurityManagers.defaultAllowedResources, rootDir(config))
                        : securityManager(LOCAL_MODULES, LOCAL_RESOURCES, rootDir(config)),
                config.evaluationTimeout()
        );
        return new Session(project, config, properties, environment);
    }

    /** Whether a file or folder is really below {@code root}, wherever links on the way may lead. */
    static boolean isInside(Path root, Path path) {
        try {
            return path.toRealPath().startsWith(root.toRealPath());
        } catch (IOException e) { // does not exist (yet)
            return path.toAbsolutePath().normalize().startsWith(root);
        }
    }

    private Path rootDir(PklConfig config) {
        return config.restrictToServerRoot() ? baseDir : null;
    }

    private static SecurityManager securityManager(List<Pattern> modules, List<Pattern> resources, Path rootDir) {
        return new AsciiSecurityManager(
                SecurityManagers.standard(modules, resources, SecurityManagers.defaultTrustLevels, rootDir));
    }

    private void applyProject(EvaluatorBuilder builder, Project project, PklConfig config) {
        List<ModuleKeyFactory> moduleReaders = List.copyOf(builder.getModuleKeyFactories());
        List<ResourceReader> resourceReaders = List.copyOf(builder.getResourceReaders());
        Path cacheDir = builder.getModuleCacheDir();
        builder.applyFromProject(project);
        if (!config.restrictToServerRoot() && config.allowNetworkImports()) {
            return; // no limits, so the project gets everything it asks for
        }

        PklEvaluatorSettings settings = project.getResolvedEvaluatorSettings();
        URI projectFile = project.getProjectFileUri();
        // External readers are programs that Pkl starts. No other limit could hold them back.
        builder.setModuleKeyFactories(moduleReaders).setResourceReaders(resourceReaders);
        if (isPresent(settings.externalModuleReaders()) || isPresent(settings.externalResourceReaders())) {
            warnOnce("Ignored the external readers of " + projectFile + ": they start programs, which needs"
                    + " restrict-to-server-root: false and allow-network-imports: true.");
        }
        if (settings.modulePath() != null) {
            ModulePathResolver resolver = new ModulePathResolver(settings.modulePath().stream()
                    .filter(entry -> isAllowed("modulePath entry", entry, projectFile, config))
                    .toList());
            builder.addModuleKeyFactory(ModuleKeyFactories.modulePath(resolver));
            builder.addResourceReader(ResourceReaders.modulePath(resolver));
        }
        if (builder.getModuleCacheDir() != null && settings.moduleCacheDir() != null
                && !isAllowed("moduleCacheDir", settings.moduleCacheDir(), projectFile, config)) {
            builder.setModuleCacheDir(cacheDir);
        }
    }

    private boolean isAllowed(String setting, Path path, URI projectFile, PklConfig config) {
        if (!config.restrictToServerRoot() || isInside(baseDir, path)) {
            return true;
        }
        warnOnce("Ignored the " + setting + " " + path + " of " + projectFile + ": it is outside the server root.");
        return false;
    }

    private static boolean isPresent(Map<?, ?> setting) {
        return setting != null && !setting.isEmpty();
    }

    private void warnOnce(String message) {
        if (logger != null && loggedWarnings.add(message)) {
            logger.warning(message);
        }
    }

    /** Dependencies on a project in another local folder are plain files, so they work without network access. */
    private static void addLocalPackages(DeclaredDependencies dependencies, List<Pattern> patterns) {
        for (DeclaredDependencies local : dependencies.localDependencies().values()) {
            URI address = URI.create("project" + local.myPackageUri());
            patterns.add(Pattern.compile(Pattern.quote(toAscii(address) + "#")));
            addLocalPackages(local, patterns);
        }
    }

    /** Percent-encodes everything outside ASCII, byte by byte, so that the name still matches the one on disk. */
    static URI toAscii(URI uri) {
        String text = uri.toString();
        if (text.chars().allMatch(c -> c < 0x80)) {
            return uri;
        }
        ByteBuffer bytes;
        try {
            bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Not a valid address: " + uri, e);
        }
        StringBuilder out = new StringBuilder(bytes.remaining() * 3);
        while (bytes.hasRemaining()) {
            byte b = bytes.get();
            if (b >= 0) {
                out.append((char) b);
            } else {
                out.append(String.format("%%%02X", b & 0xFF));
            }
        }
        return URI.create(out.toString());
    }

    /**
     * Pkl's own security manager cannot turn an address such as {@code file:///srv/ร้านค้า/shop.pkl} into a path
     * ("Bad escape"), so it gets every address in its ASCII form.
     */
    private record AsciiSecurityManager(SecurityManager delegate) implements SecurityManager {

        private interface Check {
            void run(URI uri) throws SecurityManagerException;
        }

        private static void check(URI uri, Check check) throws SecurityManagerException {
            URI ascii = toAscii(uri);
            try {
                check.run(ascii);
            } catch (SecurityManagerException e) { // show the address the way it was written
                throw new SecurityManagerException(e.getMessage().replace(ascii.toString(), uri.toString()));
            }
        }

        @Override
        public void checkResolveModule(URI uri) throws SecurityManagerException {
            check(uri, delegate::checkResolveModule);
        }

        @Override
        public void checkResolveResource(URI uri) throws SecurityManagerException {
            check(uri, delegate::checkResolveResource);
        }

        @Override
        public void checkReadResource(URI uri) throws SecurityManagerException {
            check(uri, delegate::checkReadResource);
        }

        @Override
        public void checkImportModule(URI importing, URI imported) throws SecurityManagerException {
            check(imported, uri -> delegate.checkImportModule(toAscii(importing), uri));
        }

        @Override
        public Path resolveSecurePath(URI uri, boolean isResource) throws SecurityManagerException, IOException {
            return delegate.resolveSecurePath(toAscii(uri), isResource);
        }
    }

    /** Evaluates one file after another. A file that hits the time limit does not affect the ones after it. */
    final class Session implements AutoCloseable {

        private final Project project;
        private final PklConfig config;
        private final Map<String, String> properties;
        private final Map<String, String> environment;
        private EvaluatorBuilder builder;
        private Evaluator evaluator;

        private Session(Project project, PklConfig config, Map<String, String> properties, Map<String, String> environment) {
            this.project = project;
            this.config = config;
            this.properties = properties;
            this.environment = environment;
        }

        PModule evaluate(ModuleSource source) {
            if (evaluator == null) {
                builder = newBuilder();
                evaluator = builder.build();
            }
            long start = System.nanoTime();
            try {
                return evaluator.evaluate(source);
            } catch (Throwable t) {
                // Pkl closes an evaluator that ran out of time, so the next file needs a new one.
                Duration timeout = builder.getTimeout();
                Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
                boolean timedOut = timeout != null && elapsed.compareTo(timeout) >= 0;
                if (timedOut || t instanceof PklBugException || !(t instanceof PklException)) {
                    close();
                }
                throw t;
            }
        }

        private EvaluatorBuilder newBuilder() {
            EvaluatorBuilder builder = EvaluatorBuilder.preconfigured();
            if (project != null) {
                applyProject(builder, project, config);
            }

            List<Pattern> modules = builder.getAllowedModules();
            List<Pattern> resources = builder.getAllowedResources();
            if (!config.allowNetworkImports()) {
                modules = new ArrayList<>(LOCAL_MODULES);
                resources = new ArrayList<>(LOCAL_RESOURCES);
                if (project != null) {
                    addLocalPackages(project.getDependencies(), modules);
                    addLocalPackages(project.getDependencies(), resources);
                }
            }
            Path rootDir = config.restrictToServerRoot() ? baseDir : builder.getRootDir();
            builder.setSecurityManager(securityManager(modules, resources, rootDir));

            if (config.evaluationTimeout() != null) {
                builder.setTimeout(config.evaluationTimeout());
            }
            return builder.addExternalProperties(properties).addEnvironmentVariables(environment);
        }

        @Override
        public void close() {
            if (evaluator != null) {
                evaluator.close();
                Closeables.closeQuietly(builder.getModuleKeyFactories());
                Closeables.closeQuietly(builder.getResourceReaders());
                evaluator = null;
            }
        }
    }
}
