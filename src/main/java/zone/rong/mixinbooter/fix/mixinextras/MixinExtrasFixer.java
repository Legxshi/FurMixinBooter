package zone.rong.mixinbooter.fix.mixinextras;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.*;

public class MixinExtrasFixer implements IClassTransformer {

    private static final String HANDLE = "org/objectweb/asm/Handle";
    private static final String ARGUMENTS = "(ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;Z)";

    @Override
    public byte[] transform(String name, String transformedName, byte[] classBytes) {
        if (classBytes == null || !transformedName.startsWith("com.llamalad7.mixinextras.")) {
            return classBytes;
        }

        ClassNode node = new ClassNode();
        ClassReader reader = new ClassReader(classBytes);
        reader.accept(node, ClassReader.EXPAND_FRAMES);

        boolean changed = false;
        for (MethodNode method : node.methods) {
            changed |= this.useCustomHandler(node.name, method);
        }

        if (!changed) return classBytes;

        ClassWriter writer = new ClassWriter(reader, 0);
        node.accept(writer);

        return writer.toByteArray();
    }

    private boolean useCustomHandler(String owner, MethodNode method) {
        Deque<AbstractInsnNode> allocations = new ArrayDeque<>();
        Set<LabelNode> removedAllocations = new HashSet<>();
        boolean changed = false;

        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction.getOpcode() == Opcodes.NEW && HANDLE.equals(((TypeInsnNode) instruction).desc)) {
                allocations.push(instruction);
            }

            if (instruction.getOpcode() != Opcodes.INVOKESPECIAL) continue;

            MethodInsnNode call = (MethodInsnNode) instruction;
            if (!HANDLE.equals(call.owner) || !"<init>".equals(call.name)) continue;

            AbstractInsnNode allocation = allocations.poll();
            if (!(ARGUMENTS + "V").equals(call.desc)) continue;

            AbstractInsnNode dup = allocation == null ? null : allocation.getNext();
            while (dup != null && dup.getOpcode() < 0) {
                dup = dup.getNext();
            }

            if (dup == null || dup.getOpcode() != Opcodes.DUP) {
                throw new IllegalStateException("Unexpected ASM Handle allocation in " + owner + "." + method.name);
            }

            for (AbstractInsnNode before = allocation.getPrevious(); before != null && before.getOpcode() < 0; before = before.getPrevious()) {
                if (before instanceof LabelNode) {
                    removedAllocations.add((LabelNode) before);
                }
            }

            method.instructions.remove(dup);
            method.instructions.remove(allocation);
            method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESTATIC, "org/spongepowered/asm/util/Handles", "create", ARGUMENTS + "L" + HANDLE + ";", false));

            changed = true;
        }

        // Remove the old stackframe references of the old handler to prefer the new one instead.
        if (!removedAllocations.isEmpty()) {
            for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
                if (instruction instanceof FrameNode) {
                    FrameNode frame = (FrameNode) instruction;
                    if (frame.local.stream().anyMatch(removedAllocations::contains)) {
                        throw new IllegalStateException("Unexpected ASM Handle local in " + owner + "." + method.name);
                    }

                    frame.stack = new ArrayList<>(frame.stack);
                    frame.stack.removeIf(removedAllocations::contains);
                }
            }
        }

        return changed;
    }
}
