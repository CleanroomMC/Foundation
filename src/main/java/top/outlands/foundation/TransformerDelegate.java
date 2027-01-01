package top.outlands.foundation;

import net.minecraft.launchwrapper.IClassNameTransformer;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.Launch;
import top.outlands.foundation.boot.TransformerHolder;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver.ClassHierarchyInfo;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.constant.ClassDesc;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;

import static net.minecraft.launchwrapper.Launch.classLoader;
import static top.outlands.foundation.boot.Foundation.LOGGER;
import static top.outlands.foundation.boot.TransformerHolder.*;

/**
 * A delegate to new and old transformer-related methods.
 */
public class TransformerDelegate {

    private static final boolean DEBUG_TRANSFORMER = Boolean.parseBoolean(System.getProperty("foundation.debug_transformer", "false"));

    /**
     * @return list of transformers.
     */
    public static List<IClassTransformer> getTransformers() {
        return transformers;
    }

    /**
     * Get explicit transformers map. It's exact same map in used, you can modify it at will.
     *
     * @return the map
     */
    public static Map<String, PriorityQueue<IExplicitTransformer>> getExplicitTransformers() {
        return explicitTransformers;
    }

    /**
     * Checking this every registration is dumb, so let's make another method
     * Do not use if you aren't Forge
     *
     * @param transformer The name transformer instance
     */
    public static void registerRenameTransformer(IClassNameTransformer transformer) {
        LOGGER.debug("Registering rename transformer: {}", transformer.getClass().getSimpleName());
        if (renameTransformer == null) {
            renameTransformer = transformer;
            registerTransformer((IClassTransformer) transformer);
        }
    }

    /**
     * Call this to register an explicit transformer.
     *
     * @param targets   Target classes' name.
     * @param className Class name of the transformer.
     */
    public static void registerExplicitTransformer(String className, String... targets) {
        if (targets.length == 0) return;
        LOGGER.debug("Registering explicit transformer: {}", className);
        if (!className.contains(".")) {
            className = className.replace('/', '.');
        }
        try {
            IExplicitTransformer instance = (IExplicitTransformer) classLoader.loadClass(className).getConstructor().newInstance();
            registerExplicitTransformer(instance, targets);
        } catch (Exception e) {
            LOGGER.error("Error registering explicit transformer class {}", className, e);
        }
    }

    public static void registerExplicitTransformer(IExplicitTransformer transformer, String... targets) {
        if (targets.length == 0) return;
        LOGGER.debug("Registering explicit transformer instance: {}", transformer.getClass().getSimpleName());
        try {
            for (var target : targets) {
                if (explicitTransformers.containsKey(target)) {
                    explicitTransformers.get(target).add(transformer);
                } else {
                    var transformerSet = new PriorityQueue<>(Comparator.comparingInt(IExplicitTransformer::getPriority));
                    transformerSet.add(transformer);
                    explicitTransformers.put(target, transformerSet);
                }
            }

        } catch (Exception e) {
            LOGGER.error("Error registering explicit transformer class {}", transformer.getClass().getSimpleName(), e);
        }
    }

    /**
     * Same as {@link net.minecraft.launchwrapper.LaunchClassLoader#registerTransformer(String)}
     *
     * @param transformerClassName class name
     */
    public static void registerTransformer(String transformerClassName) {
        if (!transformerClassName.contains(".")) {
            transformerClassName = transformerClassName.replace('/', '.');
        }
        LOGGER.debug("Registering transformer: {}", transformerClassName);
        try {
            IClassTransformer transformer = (IClassTransformer) classLoader.loadClass(transformerClassName).getConstructor().newInstance();
            transformers.add(transformer);
            transformers.sort(Comparator.comparingInt(IClassTransformer::getPriority));
        } catch (Exception e) {
            LOGGER.error("Error registering transformer class {}", transformerClassName, e);
        }
    }

    /**
     * In case you want to control how the transformer is initialized, in which you could <b>new</b> it yourself.
     *
     * @param transformer The transformer
     */
    public static void registerTransformer(IClassTransformer transformer) {
        LOGGER.debug("Registering transformer instance: {}", transformer.getClass().getName());
        transformers.add(transformer);
    }

    /**
     * Call this with class name to remove all transformers with target class name.
     *
     * @param name The transformer name you want to un-register
     */
    public static void unRegisterTransformer(String name) {
        LOGGER.debug("Unregistering all transformers call: {}", name);
        try {
            transformers.stream().filter(transformer -> transformer.getClass().getName().equals(name)).forEach(transformers::remove);
            transformers.sort(Comparator.comparingInt(IClassTransformer::getPriority));
        } catch (Exception e) {
            LOGGER.error("Error removing transformer class {}", name, e);
        }
    }

    /**
     * Call this to remove your transformer, you need to keep track of the instances yourself.
     *
     * @param transformer The transformer you want to un-register
     */
    public static void unRegisterTransformer(IClassTransformer transformer) {
        LOGGER.debug("Unregistering transformer: {}", transformer.getClass().getSimpleName());
        try {
            transformers.remove(transformer);
            transformers.sort(Comparator.comparingInt(IClassTransformer::getPriority));
        } catch (Exception e) {
            LOGGER.error("Error removing transformer class {}", transformer, e);
        }
    }

    /**
     * A {@link ClassHierarchyResolver} that make {@link ClassFile#verify} works with notch names
     */
    private static ClassHierarchyResolver newRemappingHierarchyResolver() {
        return classDesc -> {
            String desc = classDesc.descriptorString();
            String internal = desc.substring(1, desc.length() - 1);
            String mapped = classLoader.untransformName(internal.replace('/', '.')).replace('.', '/');
            boolean remapped = !mapped.equals(internal);
            InputStream stream = classLoader.getResourceAsStream(mapped + ".class");
            if (stream == null && remapped) {
                // fall back to the literal name in case the jar is already
                // deobfuscated and file names match the query form
                stream = classLoader.getResourceAsStream(internal + ".class");
                remapped = false;
            }
            if (stream == null) {
                return null; // unknown → optimistic verification
            }
            try (InputStream in = stream) {
                ClassReader reader = new ClassReader(in);
                if ((reader.getAccess() & Opcodes.ACC_INTERFACE) != 0) {
                    return ClassHierarchyInfo.ofInterface();
                }
                String superName = reader.getSuperName();
                if (superName != null && remapped) {
                    superName = classLoader.transformName(superName.replace('/', '.')).replace('.', '/');
                }
                return ClassHierarchyInfo.ofClass(
                        superName == null ? null : ClassDesc.ofDescriptor("L" + superName + ";"));
            } catch (Throwable t) {
                return null; // diagnostics must never break verification
            }
        };
    }

    /**
     * We use lambda trick to fill method implementations after the class loader ready
     *
     * @param holder The one and only handler
     */
    static void fillTransformerHolder(TransformerHolder holder) {
        explicitTransformers = new TreeMap<>();
        transformers = new CopyOnWriteArrayList<>();
        if (DEBUG_TRANSFORMER) {
            final ClassFile verifier = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                    newRemappingHierarchyResolver()));
            holder.runTransformersFunction = (name, transformedName, basicClass) -> {
                byte[] before;
                for (final IClassTransformer transformer : transformers) {
                    before = basicClass;
                    basicClass = transformer.transform(name, transformedName, basicClass);
                    if (basicClass != before && basicClass != null) {
                        try {
                            final List<VerifyError> errors = verifier.verify(basicClass);
                            if (!errors.isEmpty()) {
                                LOGGER.error("Transformer {} produced invalid class for {}: {}",
                                        transformer, transformedName, errors);
                            }
                        } catch (Throwable t) {
                            // diagnostics must never break the actual class load
                            LOGGER.error("Class file verification failed for {} after transformer {}: {}",
                                    transformedName, transformer, t);
                        }
                    }
                }
                return basicClass;
            };
        } else {
            holder.runTransformersFunction = (name, transformedName, basicClass) -> {
                for (final IClassTransformer transformer : transformers) {
                    basicClass = transformer.transform(name, transformedName, basicClass);
                }
                return basicClass;
            };
        }
        holder.registerTransformerFunction = TransformerDelegate::registerTransformer;
        if (DEBUG_TRANSFORMER) {
            holder.runExplicitTransformersFunction = (name, basicClass) -> {
                if (explicitTransformers.containsKey(name)) {
                    PriorityQueue<IExplicitTransformer> queue = explicitTransformers.get(name);
                    if (queue != null) {
                        while (!queue.isEmpty()) {
                            IExplicitTransformer transformer = queue.poll();
                            byte[] before = basicClass;
                            basicClass = transformer.transform(basicClass); // We are not doing hotswap, so classes only loaded once. Let's free their memory
                            if (basicClass != before && basicClass != null) {
                                LOGGER.debug("Class {} has been modified by explicit transformer {}", name, transformer);
                            }
                        }
                        explicitTransformers.remove(name); // GC
                    }
                }
                return basicClass;
            };
        } else {
            holder.runExplicitTransformersFunction = (name, basicClass) -> {
                if (explicitTransformers.containsKey(name)) {
                    PriorityQueue<IExplicitTransformer> queue = explicitTransformers.get(name);
                    if (queue != null) {
                        while (!queue.isEmpty()) {
                            basicClass = queue.poll().transform(basicClass); // We are not doing hotswap, so classes only loaded once. Let's free their memory
                        }
                        explicitTransformers.remove(name); // GC
                    }
                }
                return basicClass;
            };
        }
        holder.transformNameFunction = s -> {
            if (renameTransformer != null) {
                return renameTransformer.remapClassName(s);
            }
            return s;
        };
        holder.unTransformNameFunction = s -> {
            if (renameTransformer != null) {
                return renameTransformer.unmapClassName(s);
            }
            return s;
        };
        holder.debugPrinter = () -> {
            LOGGER.debug("=================== Running transformers ==================");
            getTransformers().stream().map(t -> t.toString() + " : " + t.getPriority()).forEach(s -> LOGGER.debug(s));
            LOGGER.debug("============== Running explicit transformers ==============");
            explicitTransformers.forEach((s, t)
                -> LOGGER.debug("{}'s transformers:{}", s, Arrays.toString(t.toArray())));
            LOGGER.debug("================= Transformer Exclusions ==================");
            classLoader.getTransformerExclusions().forEach(s -> LOGGER.debug(s));
            LOGGER.debug("====================== Class Paths ========================");
            Arrays.stream(classLoader.getURLs()).forEach(s -> LOGGER.debug(s));
        };
    }
}
