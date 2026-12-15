package io.github.nickid2018.decompiler;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.java.decompiler.main.extern.IVariableNameProvider;
import org.jetbrains.java.decompiler.main.extern.IVariableNamingFactory;
import org.jetbrains.java.decompiler.modules.decompiler.vars.VarVersionPair;
import org.jetbrains.java.decompiler.struct.StructMethod;
import org.jetbrains.java.decompiler.struct.attr.StructLocalVariableTableAttribute;
import org.jetbrains.java.decompiler.struct.gen.VarType;
import org.jetbrains.java.decompiler.util.Pair;

import java.lang.reflect.Constructor;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class SmartJADNameProvider implements IVariableNameProvider {
    private static final String JAD_PROVIDER_CLASS =
        "org.vineflower.variablerenaming.JADNameProvider";
    private static final Pattern GENERATED = Pattern.compile("var\\d+(_\\d+)?");
    private static final Set<String> RESERVED = Set.of(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue",
        "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if",
        "implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private",
        "protected", "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
        "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null", "var", "record",
        "sealed", "permits", "yield");
    private final boolean hasLvt;
    private final Set<Integer> allLvtSlots = new HashSet<>();
    private final Set<String> usedLvtNames = new HashSet<>();
    private final IVariableNameProvider delegate;

    public SmartJADNameProvider(StructMethod wrapper, ClassLoader pluginLoader) {
        StructLocalVariableTableAttribute lvt = wrapper.getLocalVariableAttr();
        if (lvt != null) {
            lvt.getMapNames().forEach((pair, name) -> {
                allLvtSlots.add(pair.var);
                if (isValidLvtName(name)) {
                    usedLvtNames.add(name);
                }
            });
        }
        this.hasLvt = !usedLvtNames.isEmpty();

        try {
            Class<?> jadClass = Class.forName(JAD_PROVIDER_CLASS, true, pluginLoader);
            Constructor<?> ctor = jadClass.getConstructor(boolean.class, StructMethod.class);
            this.delegate = (IVariableNameProvider) ctor.newInstance(true, wrapper);
        } catch (Exception e) {
            throw new RuntimeException("Failed to instantiate JADNameProvider", e);
        }
    }

    private static boolean isValidLvtName(String name) {
        if (name == null || name.isEmpty() || "this".equals(name)) {
            return false;
        }
        if (GENERATED.matcher(name).matches() || name.indexOf('$') >= 0 || RESERVED.contains(name)) {
            return false;
        }
        return true;
    }

    private static boolean isThrowableType(String typeName) {
        if (typeName == null) {
            return false;
        }
        int lt = typeName.indexOf('<');
        if (lt >= 0) {
            typeName = typeName.substring(0, lt);
        }
        return typeName.endsWith("Throwable")
            || typeName.endsWith("Exception")
            || typeName.endsWith("Error");
    }

    @Override
    public synchronized Map<VarVersionPair, String> rename(Map<VarVersionPair, Pair<VarType, String>> entries) {
        Map<VarVersionPair, Pair<VarType, String>> fallbackEntries = new LinkedHashMap<>();

        for (Map.Entry<VarVersionPair, Pair<VarType, String>> entry : entries.entrySet()) {
            VarVersionPair v = entry.getKey();
            String type = entry.getValue().b;
            if ("this".equals(type)) {
                continue;
            }

            if (hasLvt) {
                if (!allLvtSlots.contains(v.var) && isThrowableType(type)) {
                    fallbackEntries.put(v, entry.getValue());
                }
            } else {
                fallbackEntries.put(v, entry.getValue());
            }
        }

        if (fallbackEntries.isEmpty()) {
            return Collections.emptyMap();
        }

        Map<VarVersionPair, String> result = delegate.rename(fallbackEntries);
        Map<VarVersionPair, String> out = new LinkedHashMap<>(result.size());
        Set<String> occupied = new HashSet<>(usedLvtNames);

        for (Map.Entry<VarVersionPair, String> entry : result.entrySet()) {
            String candidate = entry.getValue();
            if (occupied.contains(candidate)) {
                String base = candidate;
                int suffix = 1;
                while (occupied.contains(base + suffix)) {
                    suffix++;
                }
                candidate = base + suffix;
            }
            occupied.add(candidate);
            out.put(entry.getKey(), candidate);
        }
        return out;
    }

    @Override
    public synchronized String renameParameter(int flags, VarType type, String name, int index) {
        if (allLvtSlots.contains(index) || isValidLvtName(name)) {
            return name;
        }
        String candidate = delegate.renameParameter(flags, type, name, index);
        if (usedLvtNames.contains(candidate)) {
            int suffix = 1;
            while (usedLvtNames.contains(candidate + suffix)) {
                suffix++;
            }
            candidate = candidate + suffix;
        }
        usedLvtNames.add(candidate);
        return candidate;
    }

    @Override
    public synchronized void addParentContext(IVariableNameProvider parent) {
        if (parent instanceof SmartJADNameProvider other) {
            this.usedLvtNames.addAll(other.usedLvtNames);
            this.delegate.addParentContext(other.delegate);
        } else {
            this.delegate.addParentContext(parent);
        }
    }

    public static class SmartJADNameProviderFactory implements IVariableNamingFactory {
        private final ClassLoader pluginLoader;

        public SmartJADNameProviderFactory(ClassLoader pluginLoader) {
            this.pluginLoader = pluginLoader;
        }

        @Override
        public @NotNull IVariableNameProvider createFactory(StructMethod wrapper) {
            return new SmartJADNameProvider(wrapper, pluginLoader);
        }
    }
}
