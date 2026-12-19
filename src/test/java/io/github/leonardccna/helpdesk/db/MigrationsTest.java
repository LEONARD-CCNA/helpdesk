package io.github.leonardccna.helpdesk.db;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MigrationsTest {
    @Test
    void scriptsSplitIntoStatementsWithoutComments() {
        String script = """
                -- a comment
                CREATE TABLE a (
                  id INT,          -- not the end yet
                  name VARCHAR(20)
                );

                INSERT INTO a VALUES (1, 'x');
                INSERT INTO a VALUES (2, 'y')""";
        List<String> s = Migrations.statements(script);
        assertEquals(3, s.size());
        assertEquals("CREATE TABLE a (\n  id INT,          -- not the end yet\n  name VARCHAR(20)\n)", s.get(0));
        assertEquals("INSERT INTO a VALUES (2, 'y')", s.get(2));
    }
}
