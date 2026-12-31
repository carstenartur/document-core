// SPDX-License-Identifier: MIT
import java.lang.invoke.MethodType;
import java.lang.reflect.*;
import java.util.*;
import java.util.jar.JarFile;

/** Binary descriptors only. No plugin constructors or class initializers run here. */
public final class ApiSurface {
    private static final String PREFIX = "io/github/carstenartur/document/";
    private static final Set<String> lines = new TreeSet<>();

    private static boolean exported(int flags) {
        return Modifier.isPublic(flags) || Modifier.isProtected(flags);
    }

    private static String descriptor(Class<?> result, Executable method) {
        return MethodType.methodType(result, method.getParameterTypes()).descriptorString();
    }

    private static void member(Class<?> owner, Member member, String name, String descriptor) {
        int flags = member.getModifiers();
        if (!exported(flags)) return;
        String suffix = (Modifier.isStatic(flags) ? "static " : "") + name + " " + descriptor;
        lines.add(owner.getName() + (Modifier.isPublic(flags) ? " public " : " protected ") + suffix);
    }

    private static void inspect(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getEnclosingClass())
            if (!exported(c.getModifiers())) return;
        lines.add(type.getName() + (type.isInterface() ? " interface" : " class"));
        if (type.getSuperclass() != null)
            lines.add(type.getName() + " extends " + type.getSuperclass().getName());
        for (Class<?> parent : type.getInterfaces())
            lines.add(type.getName() + " implements " + parent.getName());
        for (Constructor<?> c : type.getDeclaredConstructors())
            member(type, c, "<init>", descriptor(void.class, c));
        for (Field f : type.getDeclaredFields())
            member(type, f, f.getName(), f.getType().descriptorString());
        // Public methods include inherited interface contracts such as RasterSource.bands.
        for (Method m : type.getMethods())
            if (m.getDeclaringClass().descriptorString().startsWith("L" + PREFIX))
                member(type, m, m.getName(), descriptor(m.getReturnType(), m));
        for (Method m : type.getDeclaredMethods())
            if (Modifier.isProtected(m.getModifiers()))
                member(type, m, m.getName(), descriptor(m.getReturnType(), m));
    }

    public static void main(String[] args) throws Exception {
        for (String path : args) {
            try (var jar = new JarFile(path)) {
                for (var entry : Collections.list(jar.entries())) {
                    var name = entry.getName();
                    if (!name.startsWith(PREFIX) || !name.endsWith(".class")) continue;
                    inspect(Class.forName(name.substring(0, name.length() - 6).replace('/', '.'),
                            false, ApiSurface.class.getClassLoader()));
                }
            }
        }
        for (var s : lines) System.out.println(s.replace(PREFIX.replace('/', '.'), "").replace(PREFIX, ""));
    }
}
