package com.open.spring.mvc.calls.privacy;

import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import java.beans.Introspector;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.MethodMetadata;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.open.spring.mvc.calls.CallsProperties;
import com.open.spring.mvc.calls.kit.CallDisplayFeedSection;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * What the code keeps, read from the compiled classes without starting Spring, so DataInventoryTest can hold
 * the data sheet against it: the tables the calls and capstone features create (their table initializers,
 * run on an in-memory SQLite), their JPA entities' tables, the room-state and TV-feed sections (classes and
 * the @Bean methods that make them), and every setting with the default a school gets out of the box.
 * Only the application's own classes are read, never a test's.
 */
final class CallsCodeCatalog {

    private static final String ROOT = "com.open.spring";
    private static final List<String> FEATURE_PACKAGES = List.of("com.open.spring.mvc.calls.", "com.open.spring.mvc.capstone.");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^:}]+:([^}]*)}");

    private final List<MetadataReader> classes = new ArrayList<>();
    private final CachingMetadataReaderFactory readers = new CachingMetadataReaderFactory();

    CallsCodeCatalog() throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        for (Resource resource : resolver.getResources("classpath*:" + ROOT.replace('.', '/') + "/**/*.class")) {
            if (resource.getURL().toString().contains("/test-classes/")) {
                continue;
            }
            classes.add(readers.getMetadataReader(resource));
        }
    }

    /** How many of the application's classes were read: a scan that found almost none proves nothing. */
    int classCount() {
        return classes.size();
    }

    /** Every table the calls and capstone table initializers create, on SQLite. */
    Set<String> tablesCreated() throws ReflectiveOperationException {
        SingleConnectionDataSource database = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            for (MetadataReader reader : classes) {
                String name = reader.getClassMetadata().getClassName();
                if (inFeaturePackage(name) && name.endsWith("TableInitializer") && reader.getClassMetadata().isConcrete()) {
                    Class<?> type = Class.forName(name);
                    Constructor<?> constructor = type.getDeclaredConstructor(JdbcTemplate.class, CallsProperties.class);
                    constructor.setAccessible(true);
                    Object initializer = constructor.newInstance(jdbc, new CallsProperties());
                    Method initialize = type.getDeclaredMethod("initialize");
                    initialize.setAccessible(true);
                    initialize.invoke(initializer);
                }
            }
            return new TreeSet<>(jdbc.queryForList(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", String.class));
        } finally {
            database.destroy();
        }
    }

    /** The table of every JPA entity in the calls and capstone packages; an entity without @Table's name fails. */
    Set<String> entityTables() {
        Set<String> tables = new TreeSet<>();
        for (MetadataReader reader : classes) {
            String name = reader.getClassMetadata().getClassName();
            if (inFeaturePackage(name) && reader.getAnnotationMetadata().hasAnnotation("jakarta.persistence.Entity")) {
                Map<String, Object> table = reader.getAnnotationMetadata().getAnnotationAttributes("jakarta.persistence.Table");
                if (table == null || String.valueOf(table.get("name")).isBlank()) {
                    throw new AssertionError(name + " is an entity with no @Table name, so the sheet can't name its table");
                }
                tables.add(String.valueOf(table.get("name")));
            }
        }
        return tables;
    }

    /** The name of every room-state section: the classes that are one and the @Bean methods that make one. */
    Set<String> roomStateSections() throws ReflectiveOperationException, IOException {
        Set<String> names = new TreeSet<>();
        for (Object section : sections(CallRoomStateSection.class)) {
            names.add(((CallRoomStateSection) section).name());
        }
        return names;
    }

    /** The name of every TV-feed section, found the same way. */
    Set<String> feedSections() throws ReflectiveOperationException, IOException {
        Set<String> names = new TreeSet<>();
        for (Object section : sections(CallDisplayFeedSection.class)) {
            names.add(((CallDisplayFeedSection) section).name());
        }
        return names;
    }

    /** Whether one of the application's classes has this simple name (HelpLineVisits, say). */
    boolean hasClassNamed(String simpleName) {
        return classes.stream().map(reader -> reader.getClassMetadata().getClassName())
                .anyMatch(name -> name.endsWith("." + simpleName));
    }

    /** Whether any of the application's classes sits in a package with this last name (mentorleads, say). */
    boolean hasPackageNamed(String packageName) {
        return classes.stream().map(reader -> reader.getClassMetadata().getClassName())
                .anyMatch(name -> name.contains("." + packageName + "."));
    }

    /**
     * Every setting a @ConfigurationProperties class binds, by its full name (calls.notes.retention-days), with
     * the default a school gets: the value in application.properties (a ${VARIABLE:default} counts as its
     * default) or else the field's own starting value.
     */
    Map<String, String> settings() throws ReflectiveOperationException, IOException {
        Properties file = new Properties();
        try (InputStream in = CallsCodeCatalog.class.getResourceAsStream("/application.properties")) {
            if (in != null) {
                file.load(in);
            }
        }
        Map<String, String> settings = new TreeMap<>();
        for (MetadataReader reader : classes) {
            Map<String, Object> annotation = reader.getAnnotationMetadata()
                    .getAnnotationAttributes(ConfigurationProperties.class.getName());
            if (annotation == null || !reader.getClassMetadata().isConcrete()) {
                continue;
            }
            String prefix = String.valueOf(annotation.get("prefix"));
            if (prefix.isBlank()) {
                prefix = String.valueOf(annotation.get("value"));
            }
            Object instance = Class.forName(reader.getClassMetadata().getClassName()).getDeclaredConstructor().newInstance();
            collect(prefix, instance, settings);
        }
        settings.replaceAll((key, javaDefault) -> {
            String configured = file.getProperty(key);
            return configured == null ? javaDefault : resolve(configured.trim());
        });
        return settings;
    }

    // Reads a settings class the way Spring Boot's binder does: a property has a getter, and a setter when it
    // is set directly; where a get and an is getter share a name (getMesh and isMesh) the get one wins. A group
    // of its own (CallsProperties.Display) is read inside its parent's name.
    private static void collect(String prefix, Object bean, Map<String, String> settings) throws ReflectiveOperationException {
        Map<String, Method> getters = new TreeMap<>();
        Set<String> setters = new TreeSet<>();
        for (String getterPrefix : List.of("is", "get")) {
            for (Method method : bean.getClass().getMethods()) {
                if (isProperty(method, getterPrefix, 0)) {
                    getters.put(propertyName(method, getterPrefix), method);
                }
            }
        }
        for (Method method : bean.getClass().getMethods()) {
            if (isProperty(method, "set", 1)) {
                setters.add(propertyName(method, "set"));
            }
        }
        for (Map.Entry<String, Method> getter : getters.entrySet()) {
            Object value = getter.getValue().invoke(bean);
            String key = prefix + "." + kebab(getter.getKey());
            if (value != null && isNested(value.getClass())) {
                collect(key, value, settings);
            } else if (setters.contains(getter.getKey())) {
                settings.put(key, String.valueOf(value));
            }
        }
    }

    private static boolean isProperty(Method method, String methodPrefix, int parameters) {
        return !Modifier.isStatic(method.getModifiers()) && method.getDeclaringClass() != Object.class
                && method.getParameterCount() == parameters && method.getName().startsWith(methodPrefix)
                && method.getName().length() > methodPrefix.length()
                && Character.isUpperCase(method.getName().charAt(methodPrefix.length()));
    }

    private static String propertyName(Method method, String methodPrefix) {
        return Introspector.decapitalize(method.getName().substring(methodPrefix.length()));
    }

    // A group of settings of its own (CallsProperties.Display): one of the application's classes, not an enum.
    private static boolean isNested(Class<?> type) {
        return type.getName().startsWith(ROOT + ".") && !type.isEnum() && !Collection.class.isAssignableFrom(type)
                && !Map.class.isAssignableFrom(type);
    }

    private static String kebab(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase();
    }

    private static String resolve(String value) {
        Matcher placeholder = PLACEHOLDER.matcher(value);
        return placeholder.matches() ? placeholder.group(1) : value;
    }

    private static boolean inFeaturePackage(String className) {
        return FEATURE_PACKAGES.stream().anyMatch(className::startsWith);
    }

    // A section's name is a constant in every one so far, so a mock that runs the real methods reads it without
    // the section's collaborators; a @Bean method runs on a mock of its class with mocks for its arguments.
    private List<Object> sections(Class<?> kind) throws ReflectiveOperationException, IOException {
        List<Object> sections = new ArrayList<>();
        AssignableTypeFilter isOne = new AssignableTypeFilter(kind);
        for (MetadataReader reader : classes) {
            String name = reader.getClassMetadata().getClassName();
            if (reader.getClassMetadata().isConcrete() && reader.getClassMetadata().isIndependent()
                    && !reader.getClassMetadata().isInterface() && isOne.match(reader, readers)) {
                sections.add(mock(Class.forName(name), withSettings().defaultAnswer(CALLS_REAL_METHODS)));
            }
            for (MethodMetadata method : reader.getAnnotationMetadata().getAnnotatedMethods(Bean.class.getName())) {
                if (method.getReturnTypeName().equals(kind.getName())) {
                    sections.add(madeBy(Class.forName(name), method.getMethodName()));
                }
            }
        }
        return sections;
    }

    private static Object madeBy(Class<?> owner, String methodName) throws ReflectiveOperationException {
        for (Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(methodName) && method.isAnnotationPresent(Bean.class)) {
                Object[] arguments = new Object[method.getParameterCount()];
                Class<?>[] types = method.getParameterTypes();
                for (int i = 0; i < types.length; i++) {
                    arguments[i] = mock(types[i]);
                }
                method.setAccessible(true);
                Object instance = mock(owner, withSettings().defaultAnswer(CALLS_REAL_METHODS));
                return method.invoke(instance, arguments);
            }
        }
        throw new AssertionError(owner.getName() + "." + methodName + " was read as a @Bean but can't be found");
    }
}
