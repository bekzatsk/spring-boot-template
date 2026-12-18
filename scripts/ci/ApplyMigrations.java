import kz.innlab.starter.config.AuthFlywayConfig;
import kz.innlab.starter.notification.config.NotificationFlywayConfig;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Applies the starters' migrations to PostgreSQL the way an application does: through the real
 * factory methods `AuthFlywayConfig.authFlyway` and `NotificationFlywayConfig.notificationFlyway`,
 * in the order the context runs them (core first). No copy of their configuration to drift.
 *
 * Run as a single-file program with both starters' classes and their runtime classpath:
 *   java -cp "$CLASSPATH" scripts/ci/ApplyMigrations.java <jdbc-url> <user> [--core-only] [--expect-up-to-date]
 * The password comes from PGPASSWORD. --core-only runs `authFlyway` alone — a database as 0.2.2
 * left it, so rows can be put in before the notification tables move. --expect-up-to-date fails if
 * either Flyway applies anything: the second run of an unchanged database must be a no-op.
 */
public class ApplyMigrations {
    public static void main(String[] args) {
        if (args.length < 2) {
            System.err.println("usage: ApplyMigrations <jdbc-url> <user> [--core-only] [--expect-up-to-date]");
            System.exit(2);
        }
        java.util.List<String> flags = java.util.Arrays.asList(args).subList(2, args.length);
        boolean coreOnly = flags.contains("--core-only");
        boolean expectUpToDate = flags.contains("--expect-up-to-date");

        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(args[0]);
        dataSource.setUser(args[1]);
        String password = System.getenv("PGPASSWORD");
        if (password != null) dataSource.setPassword(password);

        Flyway auth = new AuthFlywayConfig().authFlyway(dataSource);
        Flyway notification = new NotificationFlywayConfig().notificationFlyway(dataSource);

        int authApplied = auth.migrate().migrationsExecuted;
        System.out.println("authFlyway: " + authApplied + " migration(s) applied");
        if (coreOnly) return;
        int notificationApplied = notification.migrate().migrationsExecuted;
        System.out.println("notificationFlyway: " + notificationApplied + " migration(s) applied");

        if (expectUpToDate && authApplied + notificationApplied > 0) {
            System.err.println("A second run applied migrations: the history did not record the first run.");
            System.exit(1);
        }
    }
}
