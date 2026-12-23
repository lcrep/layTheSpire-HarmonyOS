import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.stream.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

// Windows/JBR equivalent of stspsvita/pipeline/typemanifest.py. Only reads class metadata.
public final class Manifest implements Opcodes {
    static String name(String s) { return s.replace('/', '.'); }
    static String ref(String s) { return name(s).replace('$','.'); }
    static String raw(String s) {
        if (!s.startsWith("L")) return "java/lang/Object";
        return s.substring(1, s.indexOf('<') < 0 ? s.length()-1 : s.indexOf('<'));
    }
    static List<String> args(String s) {
        List<String> result = new ArrayList<>();
        int start = s.indexOf('<')+1;
        if (start == 0) return result;
        for (int i=start, depth=1; i<s.length() && depth>0; i++) {
            switch(s.charAt(i)) {
                case '<' -> depth++;
                case '>' -> depth--;
                case ';' -> { if (depth==1) { result.add(s.substring(start,i+1)); start=i+1; } }
            }
        }
        return result;
    }
    static String defaultValue(Type t) {
        return switch(t.getSort()) {
            case Type.BOOLEAN -> "false";
            case Type.OBJECT,Type.ARRAY -> "("+ref(t.getClassName())+")null";
            default -> "("+t.getClassName()+")0";
        };
    }
    public static void main(String[] argv) throws Exception {
        var src = new StringBuilder("""
            package com.stsvita.gen;
            import com.google.gson.Gson;
            import com.google.gson.internal.ParamType;
            import com.google.gson.reflect.TypeToken;
            public final class TypeManifest {
              public static void install() {
            """);
        var todo = new TreeSet<String>();
        var classes = new TreeMap<String,ClassNode>();
        int tokens=0;
        try (JarFile jar = new JarFile(argv[0],false)) {
            for (JarEntry e: Collections.list(jar.entries())) {
                if (!e.getName().matches("(com/megacrit|de/robojumper)/.*\\.class")) continue;
                ClassNode c = new ClassNode();
                try (var in=jar.getInputStream(e)) {
                    new ClassReader(in).accept(c,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
                }
                if ("com/google/gson/reflect/TypeToken".equals(c.superName) && c.signature!=null) {
                    String t = args(c.signature).get(0);
                    src.append("TypeToken.stsvRegister(\""+name(c.name)+"\", ParamType.of("+ref(raw(t))+".class");
                    for (String a:args(t)) {
                        src.append(", "+ref(raw(a))+".class");
                        todo.add(raw(a));
                    }
                    src.append("));\n");
                    tokens++;
                }
                for (MethodNode m:c.methods) {
                    String literal=null;
                    for (var i:m.instructions) {
                        if (i instanceof LdcInsnNode l && l.cst instanceof Type t && t.getSort()==Type.OBJECT) literal=t.getInternalName();
                        if (i instanceof MethodInsnNode call && call.owner.equals("com/google/gson/Gson")
                            && call.name.equals("fromJson") && call.desc.contains("Ljava/lang/Class;") && literal!=null) todo.add(literal);
                    }
                    m.instructions.clear();
                }
                classes.put(c.name,c);
            }
        }
        var seen = new TreeSet<String>();
        var fields = new StringBuilder();
        while (!todo.isEmpty()) {
            String n = todo.pollFirst();
            ClassNode c = classes.get(n);
            if (c==null || !seen.add(n)) continue;
            todo.add(c.superName);
            if ((c.access & (ACC_PUBLIC|ACC_ABSTRACT))==ACC_PUBLIC && !n.matches(".*\\$[0-9].*")) {
                c.methods.stream().filter(m->m.name.equals("<init>") && (m.access & ACC_PUBLIC)!=0)
                  .map(m->Type.getArgumentTypes(m.desc)).min(Comparator.comparingInt(a->a.length)).ifPresent(a->{
                    String vals=Arrays.stream(a).map(Manifest::defaultValue).collect(Collectors.joining(", "));
                    src.append("Gson.stsvRegisterFactory(\""+name(n)+"\", () -> new "+ref(n)+"("+vals+"));\n");
                });
            }
            var names = new ArrayList<String>();
            for (FieldNode f:c.fields) {
                if ((f.access & ACC_STATIC)!=0) continue;
                names.add(f.name);
                String type=raw(f.desc.replace("[",""));
                todo.add(type);
                if (f.signature==null || !type.matches("java/util/(HashMap|Map|List|ArrayList|LinkedList)")) continue;
                var a=args(f.signature);
                if (a.isEmpty()) continue;
                String elem=raw(a.get(type.endsWith("Map") ? 1:0));
                todo.add(elem);
                src.append("Gson.stsvRegisterFieldElem(\""+name(n)+"#"+f.name+"\", "+ref(elem)+".class);\n");
            }
            if (!names.isEmpty()) fields.append(name(n)+" "+String.join(" ",names)+"\n");
        }
        Files.writeString(Path.of("work/src/com/stsvita/gen/TypeManifest.java"),src+"}}\n");
        Files.writeString(Path.of("work/classes/stsvita-reflect.txt"),fields);
        System.out.printf("%d classes, %d tokens, %d binding types%n",classes.size(),tokens,seen.size());
    }
}
