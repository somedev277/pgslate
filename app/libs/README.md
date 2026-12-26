# postgresql-42.7.4-android.jar

Official PostgreSQL JDBC driver 42.7.4 (BSD-2-Clause license) from Maven Central, packaged without `org.postgresql.util.PGPropertyMaxResultBufferParser`.

That class references `java.lang.management.ManagementFactory`, which is unavailable on Android and invoked on every connection. It is replaced by `app/src/main/java/org/postgresql/util/PGPropertyMaxResultBufferParser.java`, which computes the same limit using `Runtime.maxMemory()`.

To regenerate: download the official JAR from Maven Central and remove the `org/postgresql/util/PGPropertyMaxResultBufferParser.class` entry (using `zip -d` or Python's `zipfile` module).
