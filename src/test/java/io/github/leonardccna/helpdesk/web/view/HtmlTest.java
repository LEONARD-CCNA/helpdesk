package io.github.leonardccna.helpdesk.web.view;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HtmlTest {
    @Test
    void valuesAreEscaped() {
        assertEquals("<p>&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;</p>",
                Html.of("<p>{}</p>", "<script>alert('x')</script> & \"").toString());
    }

    @Test
    void attributeValuesCantBreakOut() {
        assertEquals("<input value=\"&quot; onfocus=&quot;alert(1)\">",
                Html.of("<input value=\"{}\">", "\" onfocus=\"alert(1)").toString());
    }

    @Test
    void htmlInsideHtmlIsNotEscapedTwice() {
        Html inner = Html.of("<b>{}</b>", "a<b");
        assertEquals("<p><b>a&lt;b</b></p>", Html.of("<p>{}</p>", inner).toString());
    }

    @Test
    void nullBecomesNothing() {
        assertEquals("<p></p>", Html.of("<p>{}</p>", (Object) null).toString());
    }

    @Test
    void theWrongNumberOfValuesIsAMistake() {
        assertThrows(IllegalArgumentException.class, () -> Html.of("<p>{} {}</p>", "one"));
        assertThrows(IllegalArgumentException.class, () -> Html.of("<p>{}</p>", "one", "two"));
    }

    @Test
    void lineBreaksAreKeptButNothingElse() {
        assertEquals("one<br>\n&lt;i&gt;two&lt;/i&gt;", Html.multiline("one\r\n<i>two</i>").toString());
    }

    @Test
    void urlsEncodeEachValueAndSkipEmptyOnes() {
        assertEquals("/tickets?q=vpn+%26+email&page=2", Html.url("/tickets", "q", "vpn & email", "status", "", "page", 2));
    }

    @Test
    void workTimeReadsNaturally() {
        assertEquals("45 min", Fmt.workTime(45, 540));
        assertEquals("3 h 20 min", Fmt.workTime(200, 540));
        assertEquals("1 day", Fmt.workTime(540, 540));
        assertEquals("2 days 4 h", Fmt.workTime(1_320, 540));
        assertEquals("1 h", Fmt.workTime(-60, 540));
    }
}
