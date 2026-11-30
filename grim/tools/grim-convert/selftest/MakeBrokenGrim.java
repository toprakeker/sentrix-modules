import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Self-test helper: writes copies of a real GrimAC jar with one simulated upstream change each, so selftest.sh can
 * check that the converter refuses them with the right rule.
 * Usage: java MakeBrokenGrim.java <grimac-bukkit.jar> <out-dir>
 *   hook.jar     the entry class calls JavaPlugin#getTextResource on itself (host lacks it -> verify hook fails)
 *   cast.jar     a Grim class casts to JavaPlugin                            (-> R4)
 *   command.jar  the cloud command manager gets null instead of the loader   (-> R6)
 *   super.jar    the entry class extends Object instead of JavaPlugin        (-> R2)
 */
public class MakeBrokenGrim {

    static final String ENTRY = "ac/grim/grimac/platform/bukkit/GrimACBukkitLoaderPlugin";

    public static void main(String[] args) throws Exception {
        Map<String, byte[]> jar = read(Path.of(args[0]));
        Path out = Path.of(args[1]);
        Files.createDirectories(out);
        ClassFile cf = ClassFile.of(ClassFile.StackMapsOption.DROP_STACK_MAPS);
        ClassModel entry = ClassFile.of().parse(jar.get(ENTRY + ".class"));
        ClassDesc self = ClassDesc.ofInternalName(ENTRY);

        // hook: add `public java.io.Reader sentrixSelftest() { return this.getTextResource("x"); }`
        byte[] hook = ClassFile.of().transformClass(entry, ClassTransform.endHandler(cb -> cb.withMethodBody(
                "selftestProbe", MethodTypeDesc.of(ClassDesc.of("java.io.Reader")), AccessFlag.PUBLIC.mask(), cob -> cob
                        .aload(0).ldc("x")
                        .invokevirtual(self, "getTextResource", MethodTypeDesc.of(ClassDesc.of("java.io.Reader"),
                                ConstantDescs.CD_String))
                        .areturn())));
        write(out.resolve("hook.jar"), jar, ENTRY, hook);

        // cast: `static Object selftestCast(Object o) { return (JavaPlugin) o; }` in the entry class
        byte[] cast = ClassFile.of().transformClass(entry, ClassTransform.endHandler(cb -> cb.withMethodBody(
                "selftestCast", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object),
                AccessFlag.PUBLIC.mask() | AccessFlag.STATIC.mask(), cob -> cob
                        .aload(0).checkcast(ClassDesc.ofInternalName("org/bukkit/plugin/java/JavaPlugin")).areturn())));
        write(out.resolve("cast.jar"), jar, ENTRY, cast);

        // command: `new LegacyPaperCommandManager(this, ...)` -> `new ...(null, ...)` (same length: aload_0 -> aconst_null)
        boolean[] armed = {false};
        int[] state = {0};
        byte[] cmd = cf.transformClass(entry, ClassTransform.transformingMethodBodies((cob, coe) -> {
            if (coe instanceof java.lang.classfile.instruction.NewObjectInstruction ni
                    && ni.className().asInternalName().contains("/incendo/cloud/")) {
                state[0] = 1;
            } else if (state[0] == 1 && coe instanceof java.lang.classfile.instruction.StackInstruction) {
                state[0] = 2;
            } else if (state[0] == 2 && coe instanceof LoadInstruction li && li.slot() == 0) {
                state[0] = 0;
                armed[0] = true;
                cob.aconst_null();
                return;
            } else {
                state[0] = 0;
            }
            cob.with(coe);
        }));
        if (!armed[0]) throw new IllegalStateException("cloud manager pattern not found");
        // stack maps were dropped above; the converter fails before it ever writes, so this jar is never loaded
        write(out.resolve("command.jar"), jar, ENTRY, cmd);

        // super: extends Object (constructor's super call retargeted too)
        byte[] sup = cf.transformClass(entry, ClassTransform.ACCEPT_ALL.andThen((cb, ce) -> {
            if (ce instanceof java.lang.classfile.Superclass) {
                cb.withSuperclass(ConstantDescs.CD_Object);
            } else {
                cb.with(ce);
            }
        }).andThen(ClassTransform.transformingMethodBodies((cob, coe) -> {
            if (coe instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESPECIAL
                    && ii.owner().asInternalName().equals("org/bukkit/plugin/java/JavaPlugin")) {
                cob.invokespecial(ConstantDescs.CD_Object, "<init>", ConstantDescs.MTD_void);
            } else {
                cob.with(coe);
            }
        })));
        write(out.resolve("super.jar"), jar, ENTRY, sup);
        System.out.println("wrote hook.jar cast.jar command.jar super.jar to " + out);
    }

    static Map<String, byte[]> read(Path p) throws Exception {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipFile z = new ZipFile(p.toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) {
                m.put(e.getName(), e.isDirectory() ? null : z.getInputStream(e).readAllBytes());
            }
        }
        return m;
    }

    static void write(Path out, Map<String, byte[]> jar, String cls, byte[] bytes) throws Exception {
        try (ZipOutputStream zo = new ZipOutputStream(Files.newOutputStream(out))) {
            for (Map.Entry<String, byte[]> e : jar.entrySet()) {
                zo.putNextEntry(new ZipEntry(e.getKey()));
                byte[] b = e.getKey().equals(cls + ".class") ? bytes : e.getValue();
                if (b != null) zo.write(b);
                zo.closeEntry();
            }
        }
    }
}
