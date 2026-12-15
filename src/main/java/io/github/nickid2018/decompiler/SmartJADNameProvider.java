package io.github.nickid2018.decompiler;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.java.decompiler.code.CodeConstants;
import org.jetbrains.java.decompiler.main.extern.IVariableNameProvider;
import org.jetbrains.java.decompiler.main.extern.IVariableNamingFactory;
import org.jetbrains.java.decompiler.modules.decompiler.vars.VarVersionPair;
import org.jetbrains.java.decompiler.struct.StructMethod;
import org.jetbrains.java.decompiler.struct.attr.StructGeneralAttribute;
import org.jetbrains.java.decompiler.struct.attr.StructLocalVariableTableAttribute;
import org.jetbrains.java.decompiler.struct.attr.StructMethodParametersAttribute;
import org.jetbrains.java.decompiler.struct.gen.MethodDescriptor;
import org.jetbrains.java.decompiler.struct.gen.VarType;
import org.jetbrains.java.decompiler.util.Pair;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SmartJADNameProvider implements IVariableNameProvider {
    private final IVariableNameProvider delegate;
    private final Map<VarVersionPair, String> lvtExactMap = new HashMap<>();
    private final Map<Integer, String> lvtSlotFallbackMap = new HashMap<>();

    public SmartJADNameProvider(boolean renameParameters, StructMethod wrapper, ClassLoader pluginLoader) {
        try {
            Class<?> jadClass = Class.forName("org.vineflower.variablerenaming.JADNameProvider", true, pluginLoader);
            Constructor<?> ctor = jadClass.getConstructor(boolean.class, StructMethod.class);
            this.delegate = (IVariableNameProvider) ctor.newInstance(renameParameters, wrapper);
        } catch (Exception e) {
            throw new RuntimeException("Failed to instantiate JADNameProvider", e);
        }

        StructLocalVariableTableAttribute lvt = wrapper.getLocalVariableAttr();
        if (lvt != null) {
            lvt.getMapNames().forEach((pair, name) -> {
                if (isValidIdentifier(name)) {
                    lvtExactMap.put(pair, name);
                    lvtSlotFallbackMap.putIfAbsent(pair.var, name);
                }
            });
        }

        StructMethodParametersAttribute methodParams = wrapper.getAttribute(StructGeneralAttribute.ATTRIBUTE_METHOD_PARAMETERS);
        if (methodParams != null) {
            List<StructMethodParametersAttribute.Entry> entries = methodParams.getEntries();
            int slot = (wrapper.getAccessFlags() & CodeConstants.ACC_STATIC) != 0 ? 0 : 1;
            VarType[] paramTypes = MethodDescriptor.parseDescriptor(wrapper.getDescriptor()).params;

            for (int i = 0; i < entries.size() && i < paramTypes.length; i++) {
                String pName = entries.get(i).myName;
                if (isValidIdentifier(pName)) {
                    lvtSlotFallbackMap.putIfAbsent(slot, pName);
                }
                VarType paramType = paramTypes[i];
                slot += (VarType.VARTYPE_LONG.equals(paramType) || VarType.VARTYPE_DOUBLE.equals(paramType)) ? 2 : 1;
            }
        }
    }

    @Override
    public Map<VarVersionPair, String> rename(Map<VarVersionPair, Pair<VarType, String>> variables) {
        Map<VarVersionPair, String> result = new HashMap<>(delegate.rename(variables));

        for (Map.Entry<VarVersionPair, Pair<VarType, String>> entry : variables.entrySet()) {
            VarVersionPair pair = entry.getKey();
            String existingName = entry.getValue().b;

            if (isValidIdentifier(existingName) && !isDefaultPlaceholder(existingName)) {
                result.put(pair, existingName);
                continue;
            }

            String originalName = lvtExactMap.get(pair);

            if (!isValidIdentifier(originalName)) {
                originalName = lvtSlotFallbackMap.get(pair.var);
            }

            if (isValidIdentifier(originalName)) {
                result.put(pair, originalName);
            }
        }

        return result;
    }

    @Override
    public String renameAbstractParameter(String name, int index) {
        if (isValidIdentifier(name) && !isDefaultPlaceholder(name)) {
            return name;
        }
        return delegate.renameAbstractParameter(name, index);
    }

    @Override
    public String renameParameter(int flags, VarType type, String name, int index) {
        if (isValidIdentifier(name) && !isDefaultPlaceholder(name)) {
            return name;
        }
        return delegate.renameParameter(flags, type, name, index);
    }

    @Override
    public void addParentContext(IVariableNameProvider renamer) {
        if (renamer instanceof SmartJADNameProvider smartRenamer) {
            delegate.addParentContext(smartRenamer.delegate);
        } else {
            delegate.addParentContext(renamer);
        }
    }

    private boolean isValidIdentifier(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        if (!Character.isJavaIdentifierStart(name.charAt(0))) {
            return false;
        }
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private boolean isDefaultPlaceholder(String name) {
        return name.matches("^(var|param)\\d+(_\\d+)?$");
    }

    public static class SmartJADNameProviderFactory implements IVariableNamingFactory {
        private final boolean renameParameters;
        private final ClassLoader pluginLoader;

        public SmartJADNameProviderFactory(ClassLoader pluginLoader) {
            this(false, pluginLoader);
        }

        public SmartJADNameProviderFactory(boolean renameParameters, ClassLoader pluginLoader) {
            this.renameParameters = renameParameters;
            this.pluginLoader = pluginLoader;
        }

        @Override
        public @NotNull IVariableNameProvider createFactory(StructMethod wrapper) {
            return new SmartJADNameProvider(renameParameters, wrapper, pluginLoader);
        }
    }
}
