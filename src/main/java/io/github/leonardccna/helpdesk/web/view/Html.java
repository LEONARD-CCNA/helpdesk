package io.github.leonardccna.helpdesk.web.view;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.stream.Collectors;

/**
 * A piece of HTML that's safe to send. Pages are built with {@link #of}: every value put into a template is
 * escaped unless it is itself an {@code Html}, so text from users can never become markup. That's the only
 * way the app produces HTML.
 */
public final class Html {
    public static final Html EMPTY = new Html("");

    private final String value;

    private Html(String value) {
        this.value = value;
    }

    /** Markup written in this codebase, never anything from a request. */
    public static Html raw(String trustedMarkup) {
        return new Html(trustedMarkup);
    }

    /**
     * Fills each {@code {}} in the template with the next value, escaping it. Too few or too many values is a
     * programming mistake and throws, so tests catch it.
     */
    public static Html of(String template, Object... values) {
        StringBuilder sb = new StringBuilder(template.length() + 64);
        int from = 0;
        int i = 0;
        while (true) {
            int at = template.indexOf("{}", from);
            if (at < 0) {
                break;
            }
            if (i >= values.length) {
                throw new IllegalArgumentException("Template has more {} than values: " + template);
            }
            sb.append(template, from, at).append(text(values[i++]));
            from = at + 2;
        }
        if (i != values.length) {
            throw new IllegalArgumentException("Template has fewer {} than values: " + template);
        }
        sb.append(template, from, template.length());
        return new Html(sb.toString());
    }

    /** Text as HTML: escapes the five characters that matter in text and quoted attributes. */
    public static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof Html h) {
            return h.value;
        }
        String s = v.toString();
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Text with its line breaks kept, for ticket descriptions and replies. */
    public static Html multiline(String s) {
        if (s == null || s.isEmpty()) {
            return EMPTY;
        }
        return new Html(text(s).replace("\r\n", "\n").replace("\n", "<br>\n"));
    }

    public static Html join(Collection<Html> parts) {
        return new Html(parts.stream().map(h -> h.value).collect(Collectors.joining("\n")));
    }

    public static Html when(boolean condition, Html html) {
        return condition ? html : EMPTY;
    }

    /**
     * A link with query parameters, each value URL-encoded: {@code url("/tickets", "q", "vpn & email")}.
     * Parameters with null or empty values are left out. Put the result into a template like any value.
     */
    public static String url(String path, Object... params) {
        StringBuilder sb = new StringBuilder(path);
        char sep = path.contains("?") ? '&' : '?';
        for (int i = 0; i + 1 < params.length; i += 2) {
            Object v = params[i + 1];
            if (v == null || v.toString().isEmpty()) {
                continue;
            }
            sb.append(sep).append(params[i]).append('=')
                    .append(URLEncoder.encode(v.toString(), StandardCharsets.UTF_8));
            sep = '&';
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Html h && h.value.equals(value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }
}
