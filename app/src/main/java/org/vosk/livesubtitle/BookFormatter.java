package org.vosk.livesubtitle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lays out punctuated speech as book text: paragraphs, headings and dialogue. Works only from what
 * can be heard, which is the words, their punctuation and the pauses between them. In doubt it
 * leaves a plain paragraph: a missing ornament is better than an invented speaker.
 */
final class BookFormatter {
    enum Kind { HEADING, PARAGRAPH, DIALOGUE }

    static final class Block {
        final Kind kind;
        /** Who speaks; only for DIALOGUE. */
        final String speaker;
        final String text;
        /** Seconds from the start of the recording. */
        final double start;

        Block(Kind kind, String speaker, String text, double start) {
            this.kind = kind;
            this.speaker = speaker;
            this.text = text;
            this.start = start;
        }
    }

    static final class Word {
        final String text;
        final double start;
        /** Silence between this word and the next, in seconds. */
        final double pause;

        Word(String text, double start, double pause) {
            this.text = text;
            this.start = start;
            this.pause = pause;
        }
    }

    private static final class Sentence {
        final List<String> words = new ArrayList<>();
        /** The pause after each word, as recorded; not kept up to date once words move. */
        final List<Double> pauses = new ArrayList<>();
        double start;
        double pause;
        double pauseAfterFirstWord;
        boolean opensParagraph;
        /** Set when this sentence opens a turn in a dialogue. */
        String speaker;

        String first() {
            return words.get(0);
        }

        String last() {
            return words.get(words.size() - 1);
        }

        String text() {
            return String.join(" ", words);
        }
    }

    private static final double MIN_PARAGRAPH_PAUSE = 0.6;
    private static final double MIN_SENTENCE_PAUSE = 0.15;
    private static final double MAX_COMPARED_PAUSE = 2;
    private static final double LABEL_PAUSE = 0.35;
    /** How much longer than between paragraphs the pauses around a heading are. */
    private static final double HEADING_PAUSE_RATIO = 1.4;
    private static final int LONG_PARAGRAPH_WORDS = 110;
    private static final int MAX_HEADING_WORDS = 7;
    private static final int MAX_INTRODUCTION_WORDS = 14;

    /** Speaker labels that are read aloud in scripts, interviews and books. */
    private static final Set<String> LABELS = set("you", "them", "me", "him", "her", "interviewer", "host",
            "guest", "narrator", "question", "answer", "ja", "ty", "on", "ona", "oni", "prowadzący",
            "prowadząca", "gość", "pytanie", "odpowiedź", "lektor");
    /** Labels that can't grammatically open a sentence, so no pause or punctuation is needed to spot them. */
    private static final Set<String> UNMISTAKABLE_LABELS = set("them");
    private static final Set<String> POLISH_PRONOUNS = set("ja", "ty", "on", "ona", "oni");
    /** After "Silence, " these continue the sentence, so the word before is no speaker. */
    private static final Set<String> RELATIVES = set("który", "która", "które", "którzy", "którego", "której",
            "gdzie", "gdy", "kiedy", "which", "who", "where", "when", "that");
    private static final Set<String> OR = set("or", "lub", "albo");
    /** Common openers that could follow a turn; anything else there may be the next speaker's name. */
    private static final Set<String> CONNECTIVES = set("yes", "no", "ok", "okay", "right", "well", "so", "oh",
            "instead", "still", "however", "then", "now", "also", "therefore", "first", "second", "third",
            "meanwhile", "moreover", "otherwise", "today", "yesterday", "again", "maybe", "perhaps", "anyway",
            "sometimes", "look", "listen", "see", "hey", "sorry", "please", "thanks", "tak", "nie", "dobrze",
            "jasne", "hej", "więc", "zatem", "jednak", "potem", "teraz", "wtedy", "wreszcie", "wczoraj",
            "dzisiaj", "dziś", "jutro", "może", "proszę", "przepraszam", "niestety", "owszem", "zresztą",
            "szczerze", "naprawdę", "oczywiście", "właśnie", "wiesz", "słuchaj");
    private static final Set<String> CHAPTER_WORDS = set("chapter", "part", "rozdział", "część");
    private static final Set<String> TITLES = set("mr", "mrs", "ms", "dr", "prof", "st", "ul", "al", "pl",
            "np", "tzn", "tj", "św", "inż", "mgr", "płk", "gen", "vs");

    private final boolean polish;

    BookFormatter(boolean polish) {
        this.polish = polish;
    }

    List<Block> format(List<Word> words) {
        List<Sentence> sentences = sentences(words);
        double paragraphPause = paragraphPause(sentences);
        boolean opens = true;
        for (Sentence s : sentences) {
            s.opensParagraph = opens;
            opens = s.pause >= paragraphPause;
        }
        markSpeakers(sentences, namesIn(words), paragraphPause);
        return blocks(sentences, headingPause(sentences, paragraphPause));
    }

    private List<Sentence> sentences(List<Word> words) {
        List<Sentence> result = new ArrayList<>();
        Sentence current = null;
        boolean quoteOpen = false;
        for (int i = 0; i < words.size(); i++) {
            Word word = words.get(i);
            if (current == null) {
                current = new Sentence();
                current.start = word.start;
                current.pauseAfterFirstWord = word.pause;
                result.add(current);
            }
            StringBuilder text = new StringBuilder();
            for (char c : word.text.replace("...", "…").replace('\'', '’').toCharArray()) {
                if (c == '"') {
                    quoteOpen = !quoteOpen;
                    text.append(quoteOpen ? openingQuote() : '”');
                } else {
                    text.append(c);
                }
            }
            current.pause = word.pause;
            if ("-–—".contains(text)) {
                // A dash that opens a sentence is the recognizer's guess at a new speaker.
                if (current.words.isEmpty()) {
                    result.remove(result.size() - 1);
                    current = null;
                    continue;
                }
                text = new StringBuilder(polish ? "–" : "—");
            }
            current.words.add(text.toString());
            current.pauses.add(word.pause);
            if (endsSentence(words, i)) current = null;
        }
        return result;
    }

    /** Words written with a capital inside a sentence, which are mostly names. */
    private static Set<String> namesIn(List<Word> words) {
        Set<String> names = new HashSet<>();
        for (int i = 1; i < words.size(); i++) {
            String word = words.get(i).text;
            if (!endsSentence(words, i - 1) && Character.isUpperCase(word.codePointAt(0))) names.add(key(word));
        }
        return names;
    }

    /** Turns spoken labels such as "Them." or "Mark, [pause]" into the speaker of what follows. */
    private static void markSpeakers(List<Sentence> sentences, Set<String> names, double paragraphPause) {
        // "... they might say [pause] them, We tried" is "... they might say." and then the label.
        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            for (int w = 1; w + 1 < s.words.size() && w <= s.pauses.size(); w++) {
                String word = s.words.get(w);
                if (s.pauses.get(w - 1) < paragraphPause || !UNMISTAKABLE_LABELS.contains(key(word)) || !word.endsWith(",")
                        || !Character.isUpperCase(s.words.get(w + 1).codePointAt(0))) continue;
                Sentence turn = new Sentence();
                turn.start = s.start;
                turn.pause = s.pause;
                turn.opensParagraph = true;
                turn.words.addAll(s.words.subList(w, s.words.size()));
                turn.words.set(0, TranscriptFormatter.capitalize(word));
                s.words.subList(w, s.words.size()).clear();
                s.words.set(w - 1, clean(s.last()) + ".");
                s.pause = paragraphPause;
                sentences.add(i + 1, turn);
                break;
            }
        }
        for (int i = 1; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            if (s.words.size() == 1 && UNMISTAKABLE_LABELS.contains(key(s.first()))
                    && sentences.get(i - 1).pause >= MIN_PARAGRAPH_PAUSE) s.opensParagraph = true;
        }

        // "Or [pause] them." is "Or:" followed by the label "Them:".
        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            if (s.words.size() < 2 || !OR.contains(key(s.first())) || !LABELS.contains(key(s.words.get(1)))
                    || s.pauseAfterFirstWord < Math.min(paragraphPause, MAX_COMPARED_PAUSE)) continue;
            Sentence or = new Sentence();
            or.words.add(clean(s.words.remove(0)) + ".");
            or.start = s.start;
            or.pause = s.pauseAfterFirstWord;
            or.opensParagraph = s.opensParagraph;
            s.words.set(0, TranscriptFormatter.capitalize(s.first()));
            s.opensParagraph = true;
            sentences.add(i++, or);
        }

        Map<String, Integer> openers = new HashMap<>();
        int labels = 0;
        for (Sentence s : sentences) {
            if (!s.opensParagraph) continue;
            String opener = key(s.first());
            Integer count = openers.get(opener);
            openers.put(opener, count == null ? 1 : count + 1);
            // "Me, I prefer tea" alone proves nothing, but may be a label where there are clear ones.
            if (opensWithLabel(s) && (setOff(s) || UNMISTAKABLE_LABELS.contains(key(s.first())))) labels++;
        }

        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            Sentence next = i + 1 < sentences.size() ? sentences.get(i + 1) : null;
            if (!s.opensParagraph) continue;
            String name = key(s.first());
            boolean alone = s.words.size() == 1;
            if (alone && (next == null || !s.first().endsWith("."))) continue;

            boolean label = labels >= 2 && opensWithLabel(s);
            if (!label && names.contains(name)) {
                boolean justNamed = i > 0 && key(sentences.get(i - 1).last()).equals(name);
                label = setOff(s) && (justNamed || openers.get(name) >= 2);
            }
            if (!label && !alone && followsTurn(sentences, i)) {
                label = setOff(s) && !CONNECTIVES.contains(name) && !RELATIVES.contains(key(s.words.get(1))) && !name.endsWith("ly")
                        && !name.endsWith("u") && !name.endsWith("o"); // Polish forms of address and adverbs
            }
            if (!label) continue;

            String speaker = clean(s.first());
            if (alone) {
                next.speaker = speaker;
                next.start = s.start;
                next.opensParagraph = true;
                sentences.remove(i);
            } else {
                s.speaker = speaker;
                s.words.remove(0);
                s.words.set(0, TranscriptFormatter.capitalize(s.first()));
            }
        }
    }

    private static boolean opensWithLabel(Sentence s) {
        String word = key(s.first());
        if (UNMISTAKABLE_LABELS.contains(word)) return true;
        if (!LABELS.contains(word)) return false;
        return s.words.size() == 1 ? s.first().endsWith(".")
                : s.first().endsWith(",") && !POLISH_PRONOUNS.contains(word); // "On, zmęczony, usiadł."
    }

    private static boolean setOff(Sentence s) {
        return s.words.size() == 1 || s.first().endsWith(",") && s.pauseAfterFirstWord >= LABEL_PAUSE;
    }

    /** Whether the paragraph just before sentence i is somebody's turn. */
    private static boolean followsTurn(List<Sentence> sentences, int i) {
        for (int j = i - 1; j >= 0; j--) {
            if (sentences.get(j).speaker != null) return true;
            if (sentences.get(j).opensParagraph) return false;
        }
        return false;
    }

    /**
     * Readers pause for one length between sentences and a longer one between paragraphs. Finds the
     * pause that best separates the two groups (Otsu's method), or infinity if there is only one.
     * Pauses are compared by ratio, so that the few very long ones around headings don't dominate.
     */
    private static double paragraphPause(List<Sentence> sentences) {
        List<Double> pauses = new ArrayList<>();
        double total = 0;
        for (int i = 0; i + 1 < sentences.size(); i++) {
            // Capped, so that one long silence doesn't form a group of its own.
            double pause = Math.min(sentences.get(i).pause, MAX_COMPARED_PAUSE);
            if (pause < MIN_SENTENCE_PAUSE) continue; // initials, as in "J. K. Rowling"
            pauses.add(pause);
            total += Math.log(pause);
        }
        Collections.sort(pauses);
        double best = 0;
        double threshold = Double.POSITIVE_INFINITY;
        double lowTotal = 0;
        for (int low = 1; low < pauses.size(); low++) {
            lowTotal += Math.log(pauses.get(low - 1));
            int high = pauses.size() - low;
            double lowMean = lowTotal / low;
            double highMean = (total - lowTotal) / high;
            double separation = (double) low * high * (highMean - lowMean) * (highMean - lowMean);
            if (highMean - lowMean >= Math.log(1.4) && separation > best) {
                best = separation;
                threshold = Math.max(MIN_PARAGRAPH_PAUSE, (pauses.get(low - 1) + pauses.get(low)) / 2);
            }
        }
        return threshold;
    }

    private static double headingPause(List<Sentence> sentences, double paragraphPause) {
        List<Double> pauses = new ArrayList<>();
        for (Sentence s : sentences) if (s.pause >= paragraphPause) pauses.add(s.pause);
        if (pauses.isEmpty()) return Double.POSITIVE_INFINITY;
        Collections.sort(pauses);
        return pauses.get(pauses.size() / 2) * HEADING_PAUSE_RATIO;
    }

    private List<Block> blocks(List<Sentence> sentences, double headingPause) {
        List<Block> blocks = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        String speaker = null;
        double start = 0;
        int length = 0;
        double pauseBefore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            Sentence next = i + 1 < sentences.size() ? sentences.get(i + 1) : null;
            if (s.opensParagraph || s.speaker != null || length >= LONG_PARAGRAPH_WORDS) {
                add(blocks, speaker, text, start);
                speaker = s.speaker;
                start = s.start;
                length = 0;
                boolean afterHeading = !blocks.isEmpty() && blocks.get(blocks.size() - 1).kind == Kind.HEADING;
                if (!afterHeading && isHeading(s, next, pauseBefore, headingPause)) {
                    blocks.add(new Block(Kind.HEADING, null, clean(s.text()), s.start));
                    pauseBefore = s.pause;
                    continue;
                }
            }
            boolean introduces = next != null && next.speaker != null && s.speaker == null && s.last().endsWith(".")
                    && (s.opensParagraph && s.words.size() <= MAX_INTRODUCTION_WORDS
                    || key(s.last()).equals(key(next.speaker)));
            if (text.length() > 0) text.append(' ');
            text.append(introduces ? clean(s.text()) + ":" : s.text());
            length += s.words.size();
            pauseBefore = s.pause;
        }
        add(blocks, speaker, text, start);
        return blocks;
    }

    private void add(List<Block> blocks, String speaker, StringBuilder text, double start) {
        if (text.length() == 0) return;
        String content = text.toString();
        text.setLength(0);
        if (speaker == null) {
            blocks.add(new Block(Kind.PARAGRAPH, null, content, start));
            return;
        }
        // In Polish the full stop goes after the closing quotation mark.
        String quoted = polish && content.endsWith(".")
                ? openingQuote() + content.substring(0, content.length() - 1) + "”."
                : openingQuote() + content + "”";
        blocks.add(new Block(Kind.DIALOGUE, speaker, quoted, start));
    }

    private static boolean isHeading(Sentence s, Sentence next, double pauseBefore, double headingPause) {
        if (next == null || !next.opensParagraph || next.speaker != null || s.speaker != null) return false;
        if (s.words.size() > MAX_HEADING_WORDS || !s.last().endsWith(".") || s.text().contains(",")) return false;
        boolean chapter = s.words.size() <= 3 && CHAPTER_WORDS.contains(key(s.first()));
        return chapter || pauseBefore >= headingPause && s.pause >= headingPause;
    }

    private char openingQuote() {
        return polish ? '„' : '“';
    }

    private static boolean endsSentence(List<Word> words, int i) {
        String word = words.get(i).text.replace("\"", "");
        if (word.endsWith("?") || word.endsWith("!")) return true;
        if (!word.endsWith(".") && !word.endsWith("…")) return false;
        if (i + 1 == words.size()) return true;
        // "w 1998 r. w Łodzi", "Dr. Smith"
        String next = words.get(i + 1).text;
        return !Character.isLowerCase(next.codePointAt(0)) && !TITLES.contains(key(word));
    }

    /** Without the closing punctuation. */
    private static String clean(String text) {
        return text.replaceAll("[.,:;!?…]+$", "");
    }

    private static String key(String text) {
        return clean(text).toLowerCase(Locale.ROOT);
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }
}
