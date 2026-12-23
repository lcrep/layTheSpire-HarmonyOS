import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Align the two name-dialog hitboxes with renderButtons on non-16:9 displays. */
public final class PopupLayout {
    private static final String POPUP = "com/megacrit/cardcrawl/ui/panels/RenamePopup";
    private static final String SETTINGS = "com/megacrit/cardcrawl/core/Settings";

    private static void anchor(MethodNode ctor, String field, float oldX, float offset) {
        for (AbstractInsnNode insn : ctor.instructions.toArray()) {
            if (!(insn instanceof FieldInsnNode hb) || hb.getOpcode() != GETFIELD
                    || !POPUP.equals(hb.owner) || !field.equals(hb.name)) continue;
            if (!(hb.getNext() instanceof LdcInsnNode x) || !Float.valueOf(oldX).equals(x.cst)
                    || !(x.getNext() instanceof FieldInsnNode scale) || scale.getOpcode() != GETSTATIC
                    || !SETTINGS.equals(scale.owner) || !"scale".equals(scale.name)
                    || scale.getNext().getOpcode() != FMUL) continue;
            // Preserve the original Y expression, hitbox size and click handling.
            InsnList center = new InsnList();
            center.add(new FieldInsnNode(GETSTATIC, SETTINGS, "WIDTH", "I"));
            center.add(new InsnNode(I2F));
            center.add(new InsnNode(FCONST_2));
            center.add(new InsnNode(FDIV));
            ctor.instructions.insertBefore(x, center);
            x.cst = offset;
            ctor.instructions.insert(scale.getNext(), new InsnNode(FADD));
            return;
        }
        throw new IllegalStateException("Unexpected name dialog layout: " + field);
    }

    public static void main(String[] args) throws Exception {
        ClassNode cls = new ClassNode();
        try (JarFile jar = new JarFile(args[0]);
             var input = jar.getInputStream(jar.getJarEntry(POPUP + ".class"))) {
            new ClassReader(input).accept(cls, 0);
        }
        MethodNode ctor = cls.methods.stream()
                .filter(m -> m.name.equals("<init>") && m.desc.equals("()V")).findFirst().orElseThrow();
        anchor(ctor, "yesHb", 854f, -100f);
        anchor(ctor, "noHb", 1066f, 106f);
        ClassWriter out = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cls.accept(out);
        Path dest = Path.of(args[1], POPUP + ".class");
        Files.createDirectories(dest.getParent());
        Files.write(dest, out.toByteArray());
    }
}
