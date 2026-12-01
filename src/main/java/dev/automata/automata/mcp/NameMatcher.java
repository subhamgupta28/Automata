package dev.automata.automata.mcp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Forgiving, speech-friendly name matching. Pure Java (no Spring) so it can be unit tested in isolation.
 *
 * <p>Order: exact name, exact alias, "contains" either way, token overlap, Levenshtein &lt;= 2.
 * The first stage that yields exactly one candidate wins; several candidates in one stage
 * is {@link Ambiguous}; the matcher never guesses between close matches.
 */
public final class NameMatcher {

    private static final Set<String> FILLER = Set.of("the", "my", "a", "an", "please", "to", "of");

    private NameMatcher() {
    }

    public sealed interface Result<T> permits Found, Ambiguous, NotFound {
    }

    public record Found<T>(T item) implements Result<T> {
    }

    public record Ambiguous<T>(List<T> items) implements Result<T> {
    }

    public record NotFound<T>(List<String> suggestions) implements Result<T> {
    }

    /** Lowercase, strip punctuation, drop filler words, collapse whitespace. */
    public static String normalize(String s) {
        if (s == null) return "";
        String cleaned = s.toLowerCase().replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        if (cleaned.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String t : cleaned.split(" ")) {
            if (t.isEmpty() || FILLER.contains(t)) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(t);
        }
        // a name that is only filler words ("the") is kept as typed
        return sb.isEmpty() ? cleaned : sb.toString();
    }

    public static <T> Result<T> match(String spoken, List<T> items,
                                      Function<T, String> nameOf,
                                      Function<T, List<String>> aliasesOf) {
        String q = normalize(spoken);
        List<T> pool = items == null ? List.of() : items.stream()
                .filter(i -> nameOf.apply(i) != null && !normalize(nameOf.apply(i)).isEmpty()).toList();
        if (q.isEmpty() || pool.isEmpty()) return notFound(q, pool, nameOf);

        // 1. exact name
        List<T> hits = pool.stream().filter(i -> normalize(nameOf.apply(i)).equals(q)).toList();
        if (!hits.isEmpty()) return decide(hits);

        // 2. exact alias
        hits = pool.stream().filter(i -> {
            List<String> al = aliasesOf == null ? null : aliasesOf.apply(i);
            return al != null && al.stream().anyMatch(a -> normalize(a).equals(q));
        }).toList();
        if (!hits.isEmpty()) return decide(hits);

        // 3. contains either way (whole-word containment, so "light" matches "light strip" but not "flight")
        hits = pool.stream().filter(i -> wordContains(normalize(nameOf.apply(i)), q)
                || wordContains(q, normalize(nameOf.apply(i)))).toList();
        if (!hits.isEmpty()) return decide(hits);

        // 4. token overlap, best Jaccard score >= 0.5
        Set<String> qt = tokens(q);
        double best = 0;
        List<T> bestItems = new ArrayList<>();
        for (T i : pool) {
            Set<String> nt = tokens(normalize(nameOf.apply(i)));
            Set<String> inter = new LinkedHashSet<>(qt);
            inter.retainAll(nt);
            Set<String> union = new LinkedHashSet<>(qt);
            union.addAll(nt);
            double score = union.isEmpty() ? 0 : (double) inter.size() / union.size();
            if (score < 0.5) continue;
            if (score > best + 1e-9) {
                best = score;
                bestItems = new ArrayList<>(List.of(i));
            } else if (Math.abs(score - best) <= 1e-9) {
                bestItems.add(i);
            }
        }
        if (!bestItems.isEmpty()) return decide(bestItems);

        // 5. Levenshtein <= 2 on whole name or alias (only for reasonably long input)
        if (q.length() >= 4) {
            int bestD = 3;
            List<T> close = new ArrayList<>();
            for (T i : pool) {
                int d = distance(q, normalize(nameOf.apply(i)));
                List<String> al = aliasesOf == null ? null : aliasesOf.apply(i);
                if (al != null) for (String a : al) d = Math.min(d, distance(q, normalize(a)));
                if (d > 2) continue;
                if (d < bestD) {
                    bestD = d;
                    close = new ArrayList<>(List.of(i));
                } else if (d == bestD) {
                    close.add(i);
                }
            }
            if (!close.isEmpty()) return decide(close);
        }
        return notFound(q, pool, nameOf);
    }

    /** Matches against a list of names (blank slots ignored); the result carries the list index. */
    public static Result<Integer> matchIndex(String spoken, List<String> names) {
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) if (!names.get(i).isBlank()) idx.add(i);
        return match(spoken, idx, names::get, i -> List.of());
    }

    private static <T> Result<T> decide(List<T> hits) {
        return hits.size() == 1 ? new Found<>(hits.get(0)) : new Ambiguous<>(List.copyOf(hits));
    }

    private static <T> Result<T> notFound(String q, List<T> pool, Function<T, String> nameOf) {
        List<String> names = pool.stream().map(nameOf).sorted(
                Comparator.comparingInt((String n) -> distance(q, normalize(n)))).toList();
        return new NotFound<>(names);
    }

    private static boolean wordContains(String hay, String needle) {
        if (needle.isEmpty()) return false;
        return (" " + hay + " ").contains(" " + needle + " ");
    }

    private static Set<String> tokens(String s) {
        Set<String> out = new LinkedHashSet<>();
        for (String t : s.split(" ")) if (!t.isEmpty()) out.add(t);
        return out;
    }

    /** Classic two-row Levenshtein distance. */
    public static int distance(String a, String b) {
        if (a.equals(b)) return 0;
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /**
     * Parses alias config such as {@code "ring light=ring right|ring lite;light strip=strip"}.
     * Keys are canonical names (normalized), values are lists of aliases.
     */
    public static Map<String, List<String>> parseAliases(String config) {
        Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        if (config == null || config.isBlank()) return out;
        for (String entry : config.split(";")) {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String name = normalize(entry.substring(0, eq));
            List<String> aliases = new ArrayList<>();
            for (String a : entry.substring(eq + 1).split("\\|")) {
                if (!a.isBlank()) aliases.add(a.trim());
            }
            if (!name.isEmpty() && !aliases.isEmpty()) out.computeIfAbsent(name, k -> new ArrayList<>()).addAll(aliases);
        }
        return out;
    }
}
