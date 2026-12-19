package io.github.leonardccna.helpdesk.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CsvTest {
    @Test
    void fieldsAreQuotedAndFormulasDefused() {
        assertEquals("HD-1,\"Printer, 2nd floor\",\"Says \"\"Offline\"\"\",'=1+1,'-5,,ok\r\n",
                TicketServlets.Export.csv("HD-1", "Printer, 2nd floor", "Says \"Offline\"", "=1+1", "-5", null, "ok"));
    }
}
