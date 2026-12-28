package com.dravorax.build;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;

@CacheableTask
public abstract class ProtectStrings extends DefaultTask {
    private static final String STRING_DESCRIPTOR = Type.getDescriptor(String.class);
    private static final String BOOTSTRAP_DESCRIPTOR = Type.getMethodDescriptor(
            Type.getType(String.class), Type.getType(MethodHandles.Lookup.class), Type.getType(String.class),
            Type.getType(Class.class), Type.getType(String.class), Type.INT_TYPE);
    private static final LocalDateTime ZIP_TIMESTAMP = LocalDateTime.of(1980, 1, 1, 0, 0);

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getInputJar();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @Input
    public abstract Property<String> getDecoderClass();

    @Input
    public abstract Property<String> getOwnNamespace();

    @TaskAction
    public void protect() throws IOException {
        Path target = getOutputJar().get().getAsFile().toPath();
        String decoder = getDecoderClass().get();
        String namespace = getOwnNamespace().get();
        if (!namespace.endsWith("/") || !decoder.startsWith(namespace)) {
            throw new IOException("The string bootstrap must be inside the plugin namespace.");
        }
        Handle bootstrap = new Handle(Opcodes.H_INVOKESTATIC, decoder, "decode", BOOTSTRAP_DESCRIPTOR, false);
        Files.createDirectories(target.getParent());
        int protectedSites = 0;
        try (ZipFile input = new ZipFile(getInputJar().get().getAsFile());
                ZipOutputStream output = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(target)))) {
            String decoderEntry = decoder + ".class";
            if (input.getEntry(decoderEntry) != null) {
                throw new IOException("String bootstrap would replace " + decoderEntry);
            }
            var entries = input.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                output.putNextEntry(newEntry(name));
                try (InputStream bytes = input.getInputStream(entry)) {
                    if (name.startsWith(namespace) && name.endsWith(".class")) {
                        byte[] original = bytes.readAllBytes();
                        ClassReader reader = new ClassReader(original);
                        // Build a fresh pool so the removed LDCs do not leave their readable values behind.
                        ClassWriter writer = new ClassWriter(0);
                        StringVisitor visitor = new StringVisitor(writer, reader.getClassName(), bootstrap);
                        reader.accept(visitor, 0);
                        protectedSites += visitor.sites;
                        output.write(visitor.sites == 0 ? original : writer.toByteArray());
                    } else {
                        bytes.transferTo(output);
                    }
                }
                output.closeEntry();
            }
            if (protectedSites == 0) {
                throw new IOException("No plugin string literals were transformed in " + namespace);
            }
            output.putNextEntry(newEntry(decoderEntry));
            output.write(relocateBootstrap(decoder));
            output.closeEntry();
        } catch (IOException | RuntimeException failure) {
            Files.deleteIfExists(target);
            throw failure;
        }
        getLogger().lifecycle("Protected {} string load sites in {}.", protectedSites, target.getFileName());
    }

    private static ZipEntry newEntry(String name) {
        ZipEntry entry = new ZipEntry(name);
        entry.setTimeLocal(ZIP_TIMESTAMP);
        return entry;
    }

    private static byte[] relocateBootstrap(String decoder) throws IOException {
        String bootstrap = Type.getInternalName(StringBootstrap.class);
        try (InputStream bytes = StringBootstrap.class.getResourceAsStream("/" + bootstrap + ".class")) {
            if (bytes == null) {
                throw new IOException("String bootstrap class is missing from the build classpath.");
            }
            ClassWriter writer = new ClassWriter(0);
            ClassReader reader = new ClassReader(bytes);
            reader.accept(new ClassRemapper(writer, new SimpleRemapper(bootstrap, decoder)), ClassReader.SKIP_DEBUG);
            return writer.toByteArray();
        }
    }

    private static String encode(String original, int seed) {
        char[] text = original.toCharArray();
        StringBootstrap.mask(text, seed);
        ByteBuffer bytes = ByteBuffer.allocate(text.length * Character.BYTES);
        bytes.asCharBuffer().put(text);
        return Base64.getEncoder().encodeToString(bytes.array());
    }

    private static final class StringVisitor extends ClassVisitor {
        private final String owner;
        private final Handle bootstrap;
        private int sites;

        private StringVisitor(ClassVisitor delegate, String owner, Handle bootstrap) {
            super(Opcodes.ASM9, delegate);
            this.owner = owner;
            this.bootstrap = bootstrap;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                String[] exceptions) {
            MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
            return new MethodVisitor(Opcodes.ASM9, delegate) {
                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof String literal && literal.length() >= 8 && literal.length() <= 2048) {
                        int seed = 31 * owner.hashCode() + ++sites;
                        String payload = encode(literal, seed);
                        super.visitLdcInsn(new ConstantDynamic("s", STRING_DESCRIPTOR, bootstrap, payload, seed));
                    } else {
                        super.visitLdcInsn(value);
                    }
                }
            };
        }
    }
}
