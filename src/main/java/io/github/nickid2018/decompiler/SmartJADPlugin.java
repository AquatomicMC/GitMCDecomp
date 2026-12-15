package io.github.nickid2018.decompiler;

import org.jetbrains.annotations.Nullable;
import org.jetbrains.java.decompiler.api.plugin.Plugin;
import org.jetbrains.java.decompiler.main.DecompilerContext;
import org.jetbrains.java.decompiler.main.extern.IVariableNamingFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Map;

public class SmartJADPlugin implements Plugin {
    private ClassLoader cachedPluginLoader;
    private IVariableNamingFactory factoryInstance;

    @Override
    public String id() {
        return "SmartJADRenamer";
    }

    @Override
    public String description() {
        return "Preserves valid LVT variable names and falls back to JAD naming.";
    }

    @Override
    public @Nullable IVariableNamingFactory getRenamingFactory() {
        return getOrCreateFactory();
    }

    @Override
    public void beforeDecompile() {
        IVariableNamingFactory factory = getOrCreateFactory();
        if (factory == null) {
            return;
        }

        try {
            ClassLoader pluginLoader = findRenamerClassLoader();
            Class<?> renamersClass = Class.forName("org.vineflower.variablerenaming.Renamers", true, pluginLoader);
            Method registerMethod = renamersClass.getMethod("registerProvider", String.class, IVariableNamingFactory.class);
            registerMethod.invoke(null, "smart-jad", factory);
        } catch (Exception ignored) {
        }

        overrideContextRenamingFactory(factory);
    }

    private IVariableNamingFactory getOrCreateFactory() {
        if (factoryInstance != null) {
            return factoryInstance;
        }
        ClassLoader loader = findRenamerClassLoader();
        if (loader != null) {
            factoryInstance = new SmartJADNameProvider.SmartJADNameProviderFactory(loader);
        }
        return factoryInstance;
    }

    private void overrideContextRenamingFactory(IVariableNamingFactory factory) {
        Object context = DecompilerContext.getCurrentContext();
        if (context == null) {
            return;
        }
        for (Field field : context.getClass().getDeclaredFields()) {
            if (IVariableNamingFactory.class.isAssignableFrom(field.getType())) {
                try {
                    field.setAccessible(true);
                    field.set(context, factory);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private ClassLoader findRenamerClassLoader() {
        if (cachedPluginLoader != null) {
            return cachedPluginLoader;
        }

        ClassLoader[] candidates = {
            Thread.currentThread().getContextClassLoader(),
            getClass().getClassLoader()
        };
        for (ClassLoader cl : candidates) {
            if (canLoadRenamers(cl)) {
                cachedPluginLoader = cl;
                return cl;
            }
        }

        Object context = DecompilerContext.getCurrentContext();
        if (context != null) {
            ClassLoader found = scanObjectForRenamerPlugin(context, 0);
            if (found != null) {
                cachedPluginLoader = found;
                return found;
            }
        }
        return null;
    }

    private boolean canLoadRenamers(ClassLoader cl) {
        if (cl == null) return false;
        try {
            Class.forName("org.vineflower.variablerenaming.Renamers", false, cl);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private ClassLoader scanObjectForRenamerPlugin(Object target, int depth) {
        if (target == null || depth > 4) return null;

        if (target instanceof Plugin p) {
            ClassLoader cl = p.getClass().getClassLoader();
            if (canLoadRenamers(cl)) return cl;
        } else if (target instanceof Collection<?> col) {
            for (Object item : col) {
                ClassLoader cl = scanObjectForRenamerPlugin(item, depth + 1);
                if (cl != null) return cl;
            }
        } else if (target instanceof Map<?, ?> map) {
            for (Object val : map.values()) {
                ClassLoader cl = scanObjectForRenamerPlugin(val, depth + 1);
                if (cl != null) return cl;
            }
        }

        Class<?> clazz = target.getClass();
        if (!clazz.getName().startsWith("org.jetbrains.java.decompiler")) return null;

        for (Field field : clazz.getDeclaredFields()) {
            try {
                field.setAccessible(true);
                ClassLoader cl = scanObjectForRenamerPlugin(field.get(target), depth + 1);
                if (cl != null) return cl;
            } catch (Exception ignored) {}
        }
        return null;
    }
}
