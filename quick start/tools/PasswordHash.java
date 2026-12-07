import java.io.Console;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.jar.JarFile;

/** Generate BCrypt with the same library bundled in the application. Requires JDK 17. */
class PasswordHash {
    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equals("--stdin"))) {
            throw new IllegalArgumentException("Usage: java tools/PasswordHash.java /path/to/app.jar [--stdin]");
        }
        char[] password;
        if (args.length == 2) {
            String line = new BufferedReader(new InputStreamReader(System.in)).readLine();
            if (line == null) throw new IllegalArgumentException("No password on stdin");
            password = line.toCharArray();
        } else {
            Console console = System.console();
            if (console == null) throw new IllegalStateException("Use an interactive terminal, or --stdin with a private pipe");
            password = console.readPassword("New password: ");
            char[] confirm = console.readPassword("Confirm password: ");
            boolean matches = Arrays.equals(password, confirm);
            Arrays.fill(confirm, '\0');
            if (!matches) { Arrays.fill(password, '\0'); throw new IllegalArgumentException("Passwords do not match"); }
        }
        if (password.length < 12) { Arrays.fill(password, '\0'); throw new IllegalArgumentException("Use at least 12 characters"); }
        if (new String(password).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            Arrays.fill(password, '\0'); throw new IllegalArgumentException("BCrypt passwords must not exceed 72 UTF-8 bytes");
        }
        Path library = Files.createTempFile("easyiot-password-", ".jar");
        try (JarFile application = new JarFile(args[0])) {
            var entry = application.stream().filter(e -> e.getName().startsWith("BOOT-INF/lib/spring-security-crypto-") && e.getName().endsWith(".jar"))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("Not an EasyIoT executable JAR: crypto library missing"));
            try (var input = application.getInputStream(entry)) {
                Files.copy(input, library, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try (var loader = new URLClassLoader(new java.net.URL[] { library.toUri().toURL() }, ClassLoader.getPlatformClassLoader())) {
                Class<?> bcrypt = loader.loadClass("org.springframework.security.crypto.bcrypt.BCrypt");
                String salt = (String) bcrypt.getMethod("gensalt", int.class).invoke(null, 12);
                String hash = (String) bcrypt.getMethod("hashpw", String.class, String.class).invoke(null, new String(password), salt);
                System.out.println(hash);
            }
        } finally {
            Arrays.fill(password, '\0');
            Files.deleteIfExists(library);
        }
    }
}
