import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.Superclass;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Turns an official GrimAC Bukkit release jar into the payload of the Sentrix module "grim" (embedded mode).
 * Java 24+ (java.lang.classfile), no dependencies. The rules are listed in RULES.md next to this file; every rule
 * checks its precondition and the run fails with "CONVERT FAILED: [rule] ..." when upstream changed too much.
 *
 * <pre>
 * java GrimConvert.java convert &lt;grimac-bukkit.jar&gt; &lt;out-payload.jar&gt;
 * java GrimConvert.java verify  &lt;payload.jar&gt; &lt;module.jar&gt; &lt;paper-server-dir&gt; [...]
 * java GrimConvert.java scan    &lt;jar&gt;          (lists every JavaPlugin reference, for investigating a new release)
 * </pre>
 */
public class GrimConvert {

    static final String CONVERTER_VERSION = "2";
    static final String JAVA_PLUGIN = "org/bukkit/plugin/java/JavaPlugin";
    static final String HOST = "dev/toprak/sentrix/grim/embedded/host/GrimHost";
    static final String META_DIR = "META-INF/sentrix-grim/";
    static final String SHADED = "ac/grim/grimac/shaded/";
    static final String BRIDGE = "dev/toprak/sentrix/grim/GrimBridge";
    static final String GRIM = "ac/grim/grimac/";
    /** Static JavaPlugin lookups that throw IllegalArgument/IllegalState for classes outside a plugin class loader. */
    static final Set<String> ALLOWED_STATIC = Set.of("getProvidingPlugin", "getPlugin");
    /** Server API packages whose members Grim's own (non-shaded) code is link-checked against. */
    static final List<String> SERVER_API = List.of("org/bukkit/", "io/papermc/", "com/destroystokyo/", "org/spigotmc/",
            "net/md_5/");

    static final List<String> failures = new ArrayList<>();
    static final List<String> report = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            usage();
        }
        switch (args[0]) {
            case "convert" -> {
                if (args.length != 3) usage();
                convert(Path.of(args[1]), Path.of(args[2]));
            }
            case "verify" -> {
                if (args.length < 4) usage();
                List<Path> servers = new ArrayList<>();
                for (int i = 3; i < args.length; i++) servers.add(Path.of(args[i]));
                verify(Path.of(args[1]), Path.of(args[2]), servers);
            }
            case "scan" -> scan(Path.of(args[1]));
            default -> usage();
        }
    }

    static void usage() {
        System.err.println("usage: GrimConvert convert <grimac-bukkit.jar> <out.jar> | verify <payload.jar> <module.jar> "
                + "<server-dir>... | scan <jar>");
        System.exit(64);
    }

    static void fail(String rule, String msg) {
        failures.add("[" + rule + "] " + msg);
    }

    static void finish(String what) {
        report.forEach(r -> System.out.println("  " + r));
        if (!failures.isEmpty()) {
            for (String f : failures) {
                System.out.println("CONVERT FAILED: " + f);
            }
            System.out.println(what + " FAILED (" + failures.size() + " problem(s)); upstream changed something the "
                    + "rules in tools/grim-convert/RULES.md expect. Fix the rule or the host, do not ship this jar.");
            System.exit(2);
        }
        System.out.println(what + " OK");
    }

    // ------------------------------------------------------------------------------------------------ convert

    static void convert(Path in, Path out) throws Exception {
        byte[] raw = Files.readAllBytes(in);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        Map<String, byte[]> entries = readJar(in);
        System.out.println("input " + in.getFileName() + " (" + entries.size() + " entries, sha256 " + sha256 + ")");

        // R1: descriptor
        if (entries.containsKey("paper-plugin.yml")) {
            fail("R1 descriptor", "the jar has a paper-plugin.yml (Paper plugin bootstrap); the converter only knows the "
                    + "plugin.yml + JavaPlugin entry point");
        }
        byte[] pluginYml = entries.get("plugin.yml");
        if (pluginYml == null) {
            fail("R1 descriptor", "no plugin.yml in the jar");
            finish("convert");
        }
        String yml = new String(pluginYml, java.nio.charset.StandardCharsets.UTF_8);
        String main = yamlScalar(yml, "main");
        String version = yamlScalar(yml, "version");
        String name = yamlScalar(yml, "name");
        if (main == null || version == null) {
            fail("R1 descriptor", "plugin.yml has no main/version");
            finish("convert");
        }
        if (!"GrimAC".equals(name)) {
            fail("R1 descriptor", "plugin.yml name is '" + name + "', expected GrimAC");
        }
        report.add("R1 descriptor: GrimAC " + version + ", entry " + main);
        String entry = main.replace('.', '/');
        byte[] entryBytes = entries.get(entry + ".class");
        if (entryBytes == null) {
            fail("R1 descriptor", "entry class " + main + " is not in the jar");
            finish("convert");
        }

        ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(resolverFor(entries)),
                ClassFile.ConstantPoolSharingOption.NEW_POOL);

        // R2: entry point superclass
        ClassModel entryModel = cf.parse(entryBytes);
        String sup = entryModel.superclass().map(c -> c.asInternalName()).orElse("");
        if (!JAVA_PLUGIN.equals(sup)) {
            fail("R2 entry point", main + " extends " + sup.replace('/', '.') + ", expected org.bukkit.plugin.java.JavaPlugin");
            finish("convert");
        }
        if (entryModel.flags().has(AccessFlag.ABSTRACT)) {
            fail("R2 entry point", main + " is abstract");
        }
        boolean hasNoArgCtor = entryModel.methods().stream()
                .anyMatch(m -> m.methodName().equalsString("<init>") && m.methodType().equalsString("()V"));
        if (!hasNoArgCtor) {
            fail("R2 entry point", main + " has no no-arg constructor");
        }
        int[] rewritten = {0};
        ClassDesc host = ClassDesc.ofInternalName(HOST);
        ClassTransform superSwap = (cb, ce) -> {
            if (ce instanceof Superclass) {
                cb.withSuperclass(host);
            } else {
                cb.with(ce);
            }
        };
        ClassTransform ownerSwap = ClassTransform.transformingMethodBodies((cob, coe) -> {
            if (coe instanceof InvokeInstruction ii && ii.owner().asInternalName().equals(JAVA_PLUGIN)
                    && ii.opcode() != Opcode.INVOKESTATIC) {
                rewritten[0]++;
                cob.invoke(ii.opcode(), host, ii.name().stringValue(), ii.typeSymbol(), false);
            } else if (coe instanceof FieldInstruction fi && fi.owner().asInternalName().equals(JAVA_PLUGIN)) {
                rewritten[0]++;
                cob.fieldAccess(fi.opcode(), host, fi.name().stringValue(), fi.typeSymbol());
            } else {
                cob.with(coe);
            }
        });
        byte[] newEntry = cf.transformClass(entryModel, superSwap.andThen(ownerSwap));
        entries.put(entry + ".class", newEntry);
        if (rewritten[0] == 0) {
            fail("R2 entry point", "no super constructor call to JavaPlugin found in " + main);
        }
        report.add("R2 entry point: superclass JavaPlugin -> " + HOST.replace('/', '.') + " (" + rewritten[0]
                + " super call(s) retargeted)");

        // R3: bStats is left alone. bStats reads its opt-out from <dataFolder>/../bStats/config.yml, which for the host is
        // plugins/Sentrix/modules/grim/bStats; the module mirrors plugins/bStats/config.yml there before Grim starts.
        int metrics = 0;
        for (Map.Entry<String, byte[]> en : entries.entrySet()) {
            String n = en.getKey();
            if (!n.endsWith(".class") || n.startsWith("META-INF/")) continue;
            ClassModel cm = cf.parse(en.getValue());
            for (MethodModel m : cm.methods()) {
                CodeModel code = m.code().orElse(null);
                if (code == null) continue;
                for (CodeElement e : code) {
                    if (e instanceof InvokeInstruction ii && ii.name().equalsString("<init>")
                            && ii.owner().asInternalName().endsWith("/bstats/bukkit/Metrics")) {
                        metrics++;
                        if (ii.type().stringValue().contains("L" + JAVA_PLUGIN + ";")) {
                            fail("R3 bStats", cm.thisClass().asInternalName() + " creates a bStats Metrics that needs a "
                                    + "JavaPlugin; the host is not one");
                        }
                    }
                }
            }
        }
        report.add("R3 bStats: " + metrics + " Metrics construction(s), unchanged (opt-out config mirrored by the module)");

        List<String> javaPluginUses = javaPluginUses(cf, entries, true);
        List<String> bad = new ArrayList<>();
        List<String> allowed = new ArrayList<>();
        for (String u : javaPluginUses) {
            if (u.startsWith("ALLOWED ")) allowed.add(u.substring(8)); else bad.add(u);
        }
        for (String b : bad) {
            fail("R4 JavaPlugin uses", b);
        }
        report.add("R4 JavaPlugin uses in Grim code: " + bad.size() + " unsupported, " + allowed.size()
                + " allowed static lookup(s) " + allowed);
        List<String> shadedUses = javaPluginUses(cf, entries, false);
        report.add("R4 JavaPlugin uses in shaded libraries (not called with the host, info only): " + shadedUses.size());

        // R6: Grim's cloud command manager is owned by the Sentrix plugin, not by the host object
        int owners = 0;
        List<String> ownerSites = new ArrayList<>();
        for (String n : new ArrayList<>(entries.keySet())) {
            if (!n.endsWith(".class") || !n.startsWith(GRIM) || n.startsWith(SHADED) || n.startsWith("META-INF/")) {
                continue;
            }
            ClassModel cm = cf.parse(entries.get(n));
            if (!usesCloudManagerCtor(cm)) continue;
            String cls = cm.thisClass().asInternalName();
            int[] count = {0};
            List<String> problems = new ArrayList<>();
            byte[] b = cf.transformClass(cm, ClassTransform.transformingMethodBodies(java.lang.classfile.CodeTransform.ofStateful(() -> new java.lang.classfile.CodeTransform() {
                int state; // 0 idle, 1 saw NEW cloud class, 2 saw DUP
                String pendingNew;
                final Deque<String> open = new ArrayDeque<>();

                @Override
                public void accept(java.lang.classfile.CodeBuilder cob, CodeElement coe) {
                    if (coe instanceof NewObjectInstruction ni && isCloud(ni.className().asInternalName())) {
                        state = 1;
                        pendingNew = ni.className().asInternalName();
                        cob.with(coe);
                        return;
                    }
                    if (state == 1 && coe instanceof StackInstruction si && si.opcode() == Opcode.DUP) {
                        state = 2;
                        cob.with(coe);
                        return;
                    }
                    if (state == 2) {
                        state = 0;
                        boolean self = coe instanceof LoadInstruction li && li.slot() == 0 && cls.equals(entry);
                        boolean loaderField = coe instanceof FieldInstruction fi && fi.opcode() == Opcode.GETSTATIC
                                && fi.owner().asInternalName().equals(entry)
                                && fi.type().stringValue().equals("L" + entry + ";");
                        cob.with(coe);
                        if (self || loaderField) {
                            cob.invokevirtual(host, "sentrixCommandOwner",
                                    MethodTypeDesc.of(ClassDesc.ofInternalName("org/bukkit/plugin/Plugin")));
                            open.push(pendingNew);
                        } else {
                            open.push("?" + pendingNew);
                        }
                        return;
                    }
                    state = 0;
                    if (coe instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESPECIAL
                            && ii.name().equalsString("<init>") && !open.isEmpty()
                            && open.peek().replace("?", "").equals(ii.owner().asInternalName())) {
                        String o = open.pop();
                        boolean pluginFirst = ii.type().stringValue().startsWith("(Lorg/bukkit/plugin/Plugin;");
                        if (pluginFirst && o.startsWith("?")) {
                            problems.add(cls + ": new " + o.substring(1) + "(<not the loader>, ...)");
                        } else if (pluginFirst) {
                            count[0]++;
                        } else if (!o.startsWith("?")) {
                            problems.add(cls + ": " + o + " constructor does not take a Plugin first");
                        }
                    }
                    cob.with(coe);
                }
            })));
            for (String pr : problems) fail("R6 commands", pr);
            if (count[0] > 0) {
                entries.put(n, b);
                owners += count[0];
                ownerSites.add(cls);
            }
        }
        if (owners == 0) {
            fail("R6 commands", "no `new <cloud command manager>(loader, ...)` found: /grim would be owned by the "
                    + "unregistered host and Paper's brigadier code fails on it (APICommandMeta.plugin NPE)");
        }
        report.add("R6 commands: " + owners + " cloud command manager(s) get the Sentrix plugin as owner " + ownerSites
                + " (Paper resolves command owners by name in the plugin manager)");
        if (!assumed.isEmpty()) {
            report.add("note: stack maps were computed assuming these classes extend Object: " + assumed);
        }

        // R5: descriptor out of the way, metadata in
        entries.remove("plugin.yml");
        entries.put(META_DIR + "plugin.yml", pluginYml);
        String props = "# written by tools/grim-convert/GrimConvert.java\n"
                + "converter.version=" + CONVERTER_VERSION + "\n"
                + "grim.version=" + version + "\n"
                + "grim.entry=" + main + "\n"
                + "grim.commit=" + grimProperty(entries, "git.commit") + "\n"
                + "source.file=" + in.getFileName() + "\n"
                + "source.sha256=" + sha256 + "\n"
                + "host=" + HOST.replace('/', '.') + "\n"
                + "rules=R1,R2,R3,R4,R5,R6\n"
                + "";
        entries.put(META_DIR + "convert.properties", props.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        report.add("R5 descriptor: plugin.yml -> " + META_DIR + "plugin.yml (Paper never loads the payload as a plugin)");

        if (failures.isEmpty()) {
            writeJar(out, entries);
            report.add("wrote " + out);
        }
        finish("convert");
    }

    static String grimProperty(Map<String, byte[]> entries, String key) {
        byte[] b = entries.get("grimac.properties");
        if (b == null) return "";
        for (String line : new String(b, java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
            if (line.startsWith(key + "=")) return line.substring(key.length() + 1).trim();
        }
        return "";
    }

    /** Lists JavaPlugin references; with grimOwn only Grim's own classes, otherwise only shaded ones. */
    static List<String> javaPluginUses(ClassFile cf, Map<String, byte[]> entries, boolean grimOwn) {
        List<String> out = new ArrayList<>();
        String jp = "L" + JAVA_PLUGIN + ";";
        for (Map.Entry<String, byte[]> en : entries.entrySet()) {
            String n = en.getKey();
            if (!n.endsWith(".class") || n.startsWith("META-INF/")) continue;
            boolean own = n.startsWith(GRIM) && !n.startsWith(SHADED);
            if (own != grimOwn) continue;
            ClassModel cm = cf.parse(en.getValue());
            String cls = cm.thisClass().asInternalName();
            cm.superclass().ifPresent(s -> {
                if (s.asInternalName().equals(JAVA_PLUGIN)) out.add(cls + " extends JavaPlugin");
            });
            for (FieldModel f : cm.fields()) {
                if (f.fieldType().stringValue().contains(jp)) out.add(cls + " field " + f.fieldName() + " is a JavaPlugin");
            }
            for (MethodModel m : cm.methods()) {
                String where = cls + "." + m.methodName() + m.methodType();
                if (m.methodType().stringValue().contains(jp)) out.add(where + " takes/returns a JavaPlugin");
                CodeModel code = m.code().orElse(null);
                if (code == null) continue;
                for (CodeElement e : code) {
                    if (e instanceof InvokeInstruction ii) {
                        String owner = ii.owner().asInternalName();
                        if (owner.equals(JAVA_PLUGIN) && ii.opcode() == Opcode.INVOKESTATIC
                                && ALLOWED_STATIC.contains(ii.name().stringValue())) {
                            out.add("ALLOWED " + where + " -> JavaPlugin." + ii.name());
                        } else if (owner.equals(JAVA_PLUGIN)) {
                            out.add(where + " calls JavaPlugin." + ii.name() + ii.type());
                        } else if (ii.type().stringValue().contains(jp)) {
                            out.add(where + " calls " + owner + "." + ii.name() + ii.type() + " (JavaPlugin parameter)");
                        }
                    } else if (e instanceof TypeCheckInstruction ti && ti.type().asInternalName().equals(JAVA_PLUGIN)) {
                        out.add(where + " " + ti.opcode().name().toLowerCase() + " JavaPlugin");
                    } else if (e instanceof FieldInstruction fi && (fi.owner().asInternalName().equals(JAVA_PLUGIN)
                            || fi.type().stringValue().contains(jp))) {
                        out.add(where + " field access " + fi.owner().asInternalName() + "." + fi.name());
                    }
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    /**
     * Cloud (incendo) classes in Grim's jar: relocated to {@code ac/grim/grimac/shaded/incendo/cloud/} up to
     * 2.3.75-62963a7 and to {@code ac/grim/grimac/shaded/cloud/} from 2.3.75-509db82 on.
     */
    static boolean isCloud(String internalName) {
        return internalName.contains("/incendo/cloud/") || internalName.contains("/shaded/cloud/");
    }

    static boolean usesCloudManagerCtor(ClassModel cm) {
        for (MethodModel m : cm.methods()) {
            CodeModel code = m.code().orElse(null);
            if (code == null) continue;
            for (CodeElement e : code) {
                if (e instanceof InvokeInstruction ii && ii.name().equalsString("<init>")
                        && isCloud(ii.owner().asInternalName())
                        && ii.type().stringValue().startsWith("(Lorg/bukkit/plugin/Plugin;")) {
                    return true;
                }
            }
        }
        return false;
    }

    static String yamlScalar(String yml, String key) {
        Matcher m = Pattern.compile("(?m)^" + key + ":\\s*['\"]?([^'\"\\r\\n]+?)['\"]?\\s*$").matcher(yml);
        return m.find() ? m.group(1).trim() : null;
    }

    static ClassHierarchyResolver resolverFor(Map<String, byte[]> entries) {
        ClassHierarchyResolver jar = ClassHierarchyResolver.ofResourceParsing(cd -> {
            String n = cd.descriptorString();
            n = n.substring(1, n.length() - 1) + ".class";
            byte[] b = entries.get(n);
            return b == null ? null : new java.io.ByteArrayInputStream(b);
        });
        // Classes outside the jar that stack map generation may ask about: the host and the Bukkit plugin types.
        ClassHierarchyResolver known = cd -> switch (cd.descriptorString()) {
            case "L" + HOST + ";" -> ClassHierarchyResolver.ClassHierarchyInfo.ofClass(
                    ClassDesc.ofInternalName("org/bukkit/plugin/PluginBase"));
            case "Lorg/bukkit/plugin/PluginBase;" -> ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ConstantDescs.CD_Object);
            case "Lorg/bukkit/plugin/Plugin;" -> ClassHierarchyResolver.ClassHierarchyInfo.ofInterface();
            default -> null;
        };
        ClassHierarchyResolver guess = cd -> {
            assumed.add(cd.descriptorString());
            return ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ConstantDescs.CD_Object);
        };
        return jar.orElse(known).orElse(ClassHierarchyResolver.defaultResolver()).orElse(guess);
    }

    static final Set<String> assumed = new TreeSet<>();

    // ------------------------------------------------------------------------------------------------ scan

    static void scan(Path jar) throws IOException {
        Map<String, byte[]> entries = readJar(jar);
        ClassFile cf = ClassFile.of();
        System.out.println("Grim's own classes:");
        javaPluginUses(cf, entries, true).forEach(s -> System.out.println("  " + s));
        System.out.println("shaded libraries:");
        javaPluginUses(cf, entries, false).forEach(s -> System.out.println("  " + s));
    }

    // ------------------------------------------------------------------------------------------------ verify

    record Info(boolean itf, boolean fin, String sup, List<String> itfs, Set<String> methods, Set<String> fields) {}

    static final class Index {
        final Map<String, byte[]> local = new HashMap<>();
        final Map<String, ZipFile> server = new HashMap<>();
        final Map<String, Info> cache = new HashMap<>();

        void addServer(List<Path> jars) throws IOException {
            for (Path p : jars) {
                ZipFile z = new ZipFile(p.toFile());
                z.stream().forEach(e -> {
                    String n = e.getName();
                    if (n.endsWith(".class") && !n.startsWith("META-INF/")) {
                        server.putIfAbsent(n.substring(0, n.length() - 6), z);
                    }
                });
            }
        }

        Info get(String name) {
            if (cache.containsKey(name)) return cache.get(name);
            byte[] bytes = local.get(name);
            try {
                if (bytes == null && server.containsKey(name)) {
                    ZipFile z = server.get(name);
                    try (InputStream in = z.getInputStream(z.getEntry(name + ".class"))) {
                        bytes = in.readAllBytes();
                    }
                }
                if (bytes == null && (name.startsWith("java/") || name.startsWith("javax/") || name.startsWith("jdk/")
                        || name.startsWith("sun/"))) {
                    try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
                        if (in != null) bytes = in.readAllBytes();
                    }
                    if (bytes == null) {
                        Path modules = java.nio.file.FileSystems.getFileSystem(java.net.URI.create("jrt:/"))
                                .getPath("/modules");
                        try (Stream<Path> mods = Files.list(modules)) {
                            for (Path m : mods.toList()) {
                                Path c = m.resolve(name + ".class");
                                if (Files.exists(c)) {
                                    bytes = Files.readAllBytes(c);
                                    break;
                                }
                            }
                        }
                    }
                }
            } catch (IOException e) {
                bytes = null;
            }
            Info info = null;
            if (bytes != null) {
                ClassModel cm = ClassFile.of().parse(bytes);
                Set<String> ms = new HashSet<>();
                for (MethodModel m : cm.methods()) ms.add(m.methodName().stringValue() + m.methodType().stringValue());
                Set<String> fs = new HashSet<>();
                for (FieldModel f : cm.fields()) fs.add(f.fieldName().stringValue() + ":" + f.fieldType().stringValue());
                info = new Info(cm.flags().has(AccessFlag.INTERFACE), cm.flags().has(AccessFlag.FINAL),
                        cm.superclass().map(c -> c.asInternalName()).orElse(null),
                        cm.interfaces().stream().map(c -> c.asInternalName()).toList(), ms, fs);
            }
            cache.put(name, info);
            return info;
        }

        /** @return null if the member resolves through the hierarchy, else the reason */
        String resolve(String owner, String member, boolean field) {
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(owner);
            while (!q.isEmpty()) {
                String c = q.poll();
                if (!seen.add(c)) continue;
                Info i = get(c);
                if (i == null) {
                    if (c.equals(owner)) return "class " + c + " missing";
                    continue;
                }
                if (field ? i.fields.contains(member) : i.methods.contains(member)) return null;
                if (!field && member.startsWith("clone()")) return null;
                if (i.sup != null) q.add(i.sup);
                q.addAll(i.itfs);
                if (i.itf) q.add("java/lang/Object");
            }
            return "member missing";
        }
    }

    record Ref(String kind, String owner, String name, String desc, boolean itfCall, String from) {}

    static void verify(Path payload, Path module, List<Path> servers) throws Exception {
        Map<String, byte[]> pay = readJar(payload);
        Map<String, byte[]> mod = readJar(module);
        byte[] props = pay.get(META_DIR + "convert.properties");
        if (props == null) {
            fail("verify", payload + " is not a converted payload (no " + META_DIR + "convert.properties)");
            finish("verify");
        }
        String entry = null;
        for (String line : new String(props, java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
            if (line.startsWith("grim.entry=")) entry = line.substring(11).replace('.', '/');
        }
        Index base = new Index();
        List<ClassModel> grimOwn = new ArrayList<>();
        List<ClassModel> all = new ArrayList<>();
        for (var e : pay.entrySet()) {
            String n = e.getKey();
            if (!n.endsWith(".class") || n.startsWith("META-INF/")) continue;
            ClassModel cm = ClassFile.of().parse(e.getValue());
            base.local.put(cm.thisClass().asInternalName(), e.getValue());
            all.add(cm);
            if (n.startsWith(GRIM) && !n.startsWith(SHADED)) grimOwn.add(cm);
        }
        for (var e : mod.entrySet()) {
            String n = e.getKey();
            if (n.endsWith(".class") && !n.startsWith("META-INF/")) {
                base.local.putIfAbsent(n.substring(0, n.length() - 6), e.getValue());
            }
        }
        if (!base.local.containsKey(HOST)) {
            fail("verify host", module + " has no " + HOST + ".class");
            finish("verify");
        }
        // References of the bridge class to Grim's API.
        Set<Ref> bridgeRefs = new HashSet<>();
        byte[] bridgeBytes = mod.get(BRIDGE + ".class");
        if (bridgeBytes == null) {
            fail("verify bridge", module + " has no " + BRIDGE + ".class");
        } else {
            ClassModel bm = ClassFile.of().parse(bridgeBytes);
            for (MethodModel m : bm.methods()) {
                CodeModel code = m.code().orElse(null);
                if (code == null) continue;
                for (CodeElement e : code) {
                    if (e instanceof InvokeInstruction ii && ii.owner().asInternalName().startsWith(GRIM)) {
                        bridgeRefs.add(new Ref(ii.opcode().name(), ii.owner().asInternalName(), ii.name().stringValue(),
                                ii.type().stringValue(), ii.isInterface(), BRIDGE));
                    } else if (e instanceof TypeCheckInstruction ti && ti.type().asInternalName().startsWith(GRIM)) {
                        bridgeRefs.add(new Ref("TYPE", ti.type().asInternalName(), "", "", false, BRIDGE));
                    } else if (e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction indy) {
                        // the functional interface a lambda / method reference is turned into
                        String t = indy.typeSymbol().returnType().descriptorString();
                        if (t.startsWith("L" + GRIM)) {
                            bridgeRefs.add(new Ref("TYPE", t.substring(1, t.length() - 1), "", "", false, BRIDGE));
                        }
                    }
                }
            }
        }
        // References whose owner is the entry class: every call Grim makes on its loader object.
        Set<Ref> hookRefs = new HashSet<>();
        Set<Ref> apiRefs = new HashSet<>();
        for (ClassModel cm : all) {
            String from = cm.thisClass().asInternalName();
            boolean own = grimOwn.contains(cm);
            for (MethodModel m : cm.methods()) {
                CodeModel code = m.code().orElse(null);
                if (code == null) continue;
                for (CodeElement e : code) {
                    Ref r = null;
                    if (e instanceof InvokeInstruction ii) {
                        r = new Ref(ii.opcode().name(), ii.owner().asInternalName(), ii.name().stringValue(),
                                ii.type().stringValue(), ii.isInterface(), from);
                    } else if (e instanceof FieldInstruction fi) {
                        r = new Ref(fi.opcode().name(), fi.owner().asInternalName(), fi.name().stringValue(),
                                fi.type().stringValue(), false, from);
                    } else if (e instanceof NewObjectInstruction ni) {
                        r = new Ref("NEW", ni.className().asInternalName(), "", "", false, from);
                    } else if (e instanceof TypeCheckInstruction ti) {
                        r = new Ref(ti.opcode().name(), ti.type().asInternalName(), "", "", false, from);
                    }
                    if (r == null) continue;
                    if (r.owner.equals(entry) || r.owner.equals(HOST)) {
                        hookRefs.add(r);
                    } else if (own && SERVER_API.stream().anyMatch(r.owner::startsWith)) {
                        apiRefs.add(r);
                    }
                }
            }
        }
        for (Path dir : servers) {
            Index idx = new Index();
            idx.local.putAll(base.local);
            List<Path> jars = new ArrayList<>();
            for (String sub : List.of("libraries", "versions")) {
                Path p = dir.resolve(sub);
                if (Files.isDirectory(p)) {
                    try (Stream<Path> s = Files.walk(p)) {
                        s.filter(x -> x.toString().endsWith(".jar")).forEach(jars::add);
                    }
                }
            }
            if (jars.isEmpty()) {
                fail("verify", dir + " has no libraries/ or versions/ jars (run java -Dpaperclip.patchonly=true -jar "
                        + "paper.jar there once)");
                continue;
            }
            idx.addServer(jars);
            String label = dir.getFileName().toString();
            // host shape
            Info hostInfo = idx.get(HOST);
            if (hostInfo.fin) fail("verify host", HOST + " is final");
            if (!hostInfo.methods.contains("<init>()V")) fail("verify host", HOST + " has no no-arg constructor");
            String hostProblem = idx.resolve(HOST, "getDataFolder()Ljava/io/File;", false);
            if (hostProblem != null) fail("verify host", label + ": " + HOST + " is not a Bukkit Plugin (" + hostProblem + ")");
            // the hook contract: everything Grim calls on its loader must resolve through the host
            Set<String> hookProblems = new TreeSet<>();
            for (Ref r : hookRefs) {
                if (r.name.isEmpty()) continue;
                boolean field = r.kind.endsWith("FIELD") || r.kind.endsWith("STATIC") && !r.kind.startsWith("INVOKE");
                String member = field ? r.name + ":" + r.desc : r.name + r.desc;
                String why = idx.resolve(r.owner, member, field);
                if (why != null) hookProblems.add(r.owner.substring(r.owner.lastIndexOf('/') + 1) + "." + member
                        + " used by " + r.from + ": " + why);
            }
            for (String p : hookProblems) fail("verify hook " + label, p);
            // the Sentrix bridge must link against this Grim's API (it is defined inside Grim's class loader)
            Set<String> bridgeProblems = new TreeSet<>();
            for (Ref r : bridgeRefs) {
                if (r.name.isEmpty()) {
                    if (idx.get(r.owner) == null) bridgeProblems.add("class " + r.owner + " missing");
                    continue;
                }
                boolean field = r.kind.endsWith("FIELD") || r.kind.endsWith("STATIC") && !r.kind.startsWith("INVOKE");
                String member = field ? r.name + ":" + r.desc : r.name + r.desc;
                String why = idx.resolve(r.owner, member, field);
                if (why != null) bridgeProblems.add(r.owner + "." + member + ": " + why);
            }
            for (String p : bridgeProblems) fail("verify bridge", "GrimBridge needs " + p + " (Grim API of this release is "
                    + "older or newer than the one the bridge is compiled against)");
            // Grim's own server API references (version-guarded calls show up here as well: info only)
            Set<String> apiProblems = new TreeSet<>();
            for (Ref r : apiRefs) {
                Info i = idx.get(r.owner);
                if (i == null) {
                    apiProblems.add("missing class " + r.owner + " (from " + r.from + ")");
                    continue;
                }
                if (r.name.isEmpty()) continue;
                boolean field = r.kind.endsWith("FIELD") || r.kind.endsWith("STATIC") && !r.kind.startsWith("INVOKE");
                String member = field ? r.name + ":" + r.desc : r.name + r.desc;
                if (idx.resolve(r.owner, member, field) != null) {
                    apiProblems.add("missing " + r.owner + "." + member + " (from " + r.from + ")");
                }
            }
            report.add(label + ": bridge references " + bridgeRefs.size() + ", unresolved " + bridgeProblems.size());
            report.add(label + ": hook references " + hookRefs.size() + ", unresolved " + hookProblems.size()
                    + "; Grim server-API references " + apiRefs.size() + ", unresolved " + apiProblems.size()
                    + " (info: Grim guards version-specific calls itself)");
            apiProblems.stream().limit(40).forEach(p -> report.add("    " + p));
            if (apiProblems.size() > 40) report.add("    ... " + (apiProblems.size() - 40) + " more");
        }
        finish("verify");
    }

    // ------------------------------------------------------------------------------------------------ jar io

    static Map<String, byte[]> readJar(Path p) throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipFile z = new ZipFile(p.toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) {
                try (InputStream in = z.getInputStream(e)) {
                    m.put(e.getName(), e.isDirectory() ? null : in.readAllBytes());
                }
            }
        }
        return m;
    }

    static void writeJar(Path out, Map<String, byte[]> entries) throws IOException {
        Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
        try (OutputStream fo = Files.newOutputStream(tmp); ZipOutputStream zo = new ZipOutputStream(fo)) {
            // the manifest first, as jar readers expect
            List<String> names = new ArrayList<>(entries.keySet());
            names.sort((a, b) -> Boolean.compare(!a.equals("META-INF/MANIFEST.MF"), !b.equals("META-INF/MANIFEST.MF")));
            for (String n : names) {
                ZipEntry e = new ZipEntry(n);
                e.setTime(315532800000L + 86400000L); // fixed time, reproducible output
                zo.putNextEntry(e);
                byte[] b = entries.get(n);
                if (b != null) zo.write(b);
                zo.closeEntry();
            }
        }
        Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    @SuppressWarnings("unused")
    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        in.transferTo(b);
        return b.toByteArray();
    }
}
