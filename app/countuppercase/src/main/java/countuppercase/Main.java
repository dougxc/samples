package countuppercase;

public class Main {
    static final int ITERATIONS = Math.max(Integer.getInteger("iterations", 1), 1);
    static final boolean STRESS_UNLOADED = Boolean.getBoolean("unloaded");

    public static void main(String[] args) throws Exception {
        System.out.println("my loader: " + Main.class.getClassLoader());

        // System.out.println("STRESS_UNLOADED: " + STRESS_UNLOADED);
        String sentence = String.join(" ", args);
        for (int iter = 0; iter < ITERATIONS; iter++) {
            if (ITERATIONS != 1) {
                System.out.println("-- iteration " + (iter + 1) + " --");
            }
            long total = 0, start = System.currentTimeMillis(), last = start;
            for (int i = 1; i < 10_000_000; i++) {
                // if (STRESS_UNLOADED) {
                //     i = identity(i, null);
                // }
                total += sentence.chars().filter(Character::isUpperCase).count();
                if (i % 1_000_000 == 0) {
                    long now = System.currentTimeMillis();
                    System.out.printf("%d (%d ms)%n", i / 1_000_000, now - last);
                    last = now;
                }
            }
            System.out.printf("total: %d (%d ms)%n", total, System.currentTimeMillis() - start);
        }
    }

    static void printSystemProperties() {
        System.getProperties().stringPropertyNames().stream().sorted()
                        .forEach(n -> System.out.printf("%s -> %s%n", n, System.getProperty(n)));
    }

    static int identity(int i, Unloaded ignore) {
        return i;
    }

    static class Unloaded {
    }
}
