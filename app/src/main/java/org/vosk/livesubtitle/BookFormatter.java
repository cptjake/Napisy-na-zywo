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
    enum Kind { HEADING, SUBHEADING, ITEM, PARAGRAPH, DIALOGUE }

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
        boolean heading;
        /** Names a list, as in "Reasons to stay:". */
        boolean listTitle;
        /** A line of a list. */
        boolean item;
        /** "Rule of thumb: ...", which is a paragraph of its own. */
        boolean rule;
        /** Ends with a colon, before somebody's turn. */
        boolean introduces;
        /** Ends with a closing quotation mark, or continues a quotation. */
        boolean quoteEnds;
        boolean quoteGoesOn;

        /** Whether it has a place of its own, outside the paragraphs. */
        boolean standsApart() {
            return heading || listTitle || item;
        }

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
    /** The usual length of a paragraph. */
    private static final int PARAGRAPH_WORDS = 50;
    private static final int MAX_QUOTED_SENTENCES = 5;
    /** This many answered questions make a recording a conversation. */
    private static final int MIN_ANSWERS = 3;
    private static final double TURN_SCORE = 20;
    private static final double MIN_LEAD_IN = 0.3;
    private static final int MAX_HEADING_WORDS = 7;
    private static final int MAX_LIST_TITLE_WORDS = 10;
    private static final int MAX_ITEM_WORDS = 24;
    private static final int MAX_STATED_ITEM_WORDS = 12;
    private static final int MAX_FRAGMENT_WORDS = 5;
    private static final int MAX_POLISH_FRAGMENT_WORDS = 4;
    /** A comma this long, compared with the usual pause between the lines of a list, starts a new line. */
    private static final double ITEM_COMMA_RATIO = 0.8;
    /** A pause this short, compared with the same, does not. */
    private static final double ITEM_JOIN_RATIO = 0.6;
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
    /** Sentence openers that carry on the thought before. */
    private static final Set<String> CONTINUES = set("and", "but", "or", "because", "later", "then", "that", "this",
            "these", "those", "instead", "also", "in fact", "of course", "for example", "for instance", "even",
            "otherwise", "still", "afterwards", "if", "all", "by");
    private static final Set<String> POLISH_CONTINUES = set("a", "i", "ale", "lub", "albo", "bo", "bowiem", "potem", "później",
            "wtedy", "to", "ta", "ten", "te", "tak", "też", "także", "również", "dlatego", "ponadto", "zresztą", "jednak",
            "może", "na przykład");
    private static final Set<String> REFERS_BACK = set("he", "she", "it", "they", "we", "you", "his", "her", "its",
            "their", "there", "such");
    private static final Set<String> POLISH_REFERS_BACK = set("on", "ona", "ono", "oni", "one", "jego", "jej", "ich", "tam", "nie");
    private static final Set<String> OPENS = set("unfortunately", "however", "finally", "now", "when", "once",
            "let’s", "imagine", "consider", "suppose", "kiedy", "gdy", "więc", "niestety", "wreszcie");
    /** Announce a new subject. */
    private static final Set<String> TURNS = set("a teraz", "teraz", "na koniec", "and now", "now let’s", "next up");
    private static final Set<String> SAYING = set("said", "says", "asked", "asks", "replied", "replies", "answered",
            "answers", "responded", "responds", "exclaimed", "insisted", "admitted", "told", "shouted", "whispered", "added", "yelled", "cried", "explained", "wondered", "thought");
    private static final Set<String> POLISH_SAYING = set("powiedział", "powiedziała", "zapytał", "zapytała", "spytał",
            "spytała", "odpowiedział", "odpowiedziała", "odparł", "odparła", "krzyknął", "krzyknęła", "szepnął",
            "szepnęła", "dodał", "dodała", "pyta", "mówi", "odpowiada", "pytam", "mówię");
    private static final Set<String> SUBJECTS = set("and", "i", "he", "she", "we", "they", "you", "who", "someone", "somebody",
            "everyone", "people", "mother", "father", "mom", "dad", "man", "woman", "boss", "doctor");
    private static final Set<String> OBJECTS = set("me", "him", "her", "us", "them", "you", "myself", "himself", "herself");
    private static final Set<String> CLAUSE_OPENERS = set("when", "after", "as", "if", "once", "while", "then", "later",
            "finally", "before");
    private static final Set<String> DETERMINERS = set("the", "a", "an", "my", "your", "his", "her", "our", "their", "one");
    /** What the lines of a list may be called. */
    private static final Set<String> LISTED = set("questions", "symptoms", "signs", "examples", "reasons", "ways", "steps",
            "rules", "tips", "benefits", "mistakes", "types", "kinds", "phrases", "pytania", "objawy", "oznaki", "przykłady",
            "powody", "sposoby", "kroki", "zasady", "wskazówki", "korzyści", "błędy", "rodzaje", "zwroty");
    /** Lists of these tell the reader what to do. */
    private static final Set<String> INSTRUCTIONS = set("ways", "steps", "rules", "tips");
    /** In Polish these need no preposition: "Objawy przemęczenia". */
    private static final Set<String> LISTED_WITH_GENITIVE = set("objawy", "oznaki", "przykłady", "rodzaje", "zasady", "korzyści");
    private static final Set<String> MODALS = set("should", "can", "could", "must", "might", "may");
    private static final Set<String> PAST = set("had", "was", "were", "did", "could", "would", "made", "got", "went", "lost",
            "came", "took", "knew", "thought", "said", "told", "felt", "found");
    private static final Set<String> AFTER_LISTED = set("to", "of", "for", "about", "that", "you", "do", "na", "o", "dla",
            "które", "przed", "przy", "po");
    /** With one of these, a few words are a sentence and not a title. */
    private static final Set<String> FINITE_VERBS = set("is", "are", "was", "were", "am", "has", "have", "had", "will", "can",
            "could", "should", "would", "must", "may", "might", "did", "does", "came", "went", "got", "took", "made", "said",
            "helps", "help", "matter", "jest", "są", "był", "była", "było", "były", "ma", "mają", "miał", "miała", "może",
            "będzie", "trzeba");
    /** Openers of remarks, which are as short as titles. */
    private static final Set<String> NOT_TITLES = set("i", "you", "he", "she", "it", "we", "they", "that", "this", "these",
            "those", "there", "here", "and", "but", "or", "so", "yes", "no", "not", "yeah", "ok", "okay", "well", "oh", "then",
            "now", "just", "maybe", "never", "always", "go", "thank", "thanks", "to", "ja", "ty", "on", "ona", "a", "ale", "i",
            "nie", "tak", "więc", "potem");
    private static final Set<String> POINTS_BACK = set("this", "these", "those", "to", "te", "ta", "ten");
    /** Words of somebody speaking rather than telling a story. */
    private static final Set<String> SPOKEN = set("you", "your", "you’re", "we", "we’re", "our", "let’s", "i’m", "i’ll",
            "i’d", "please");
    private static final Set<String> THEN = set("and", "then", "so");
    private static final Set<String> ASIDES = set("as", "like");
    private static final Set<String> NOT_SAID = set("however", "though", "that", "when", "while", "with", "and", "but",
            "if", "whether", "in", "for", "after", "before", "to", "as", "because", "too", "which", "who");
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
        joinRules(sentences);
        markLists(sentences);
        markHeadings(sentences, paragraphPause);
        setOffRules(sentences);
        markIntroductions(sentences);
        quoteReportedSpeech(sentences, !Double.isInfinite(paragraphPause));
        groupIntoParagraphs(sentences);
        return blocks(sentences);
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

    private static void markHeadings(List<Sentence> sentences, double paragraphPause) {
        double headingPause = headingPause(sentences, paragraphPause);
        double pauseBefore = Double.POSITIVE_INFINITY;
        boolean afterHeading = false;
        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            Sentence next = i + 1 < sentences.size() ? sentences.get(i + 1) : null;
            // A recording that starts in mid-speech starts with a scrap of a sentence, not with a title.
            boolean scrap = i == 0 && s.start < MIN_LEAD_IN;
            s.heading = !s.standsApart() && !afterHeading && (s.opensParagraph
                    && isHeading(s, next, scrap ? 0 : pauseBefore, headingPause)
                    // A rule of thumb sums up a section, so a title after it needs no long pauses.
                    || i > 0 && isRule(sentences.get(i - 1)) && next != null && next.words.size() > MAX_HEADING_WORDS
                    && looksLikeTitle(s));
            afterHeading = s.heading;
            pauseBefore = s.pause;
        }
    }

    private static boolean looksLikeTitle(Sentence s) {
        if (s.words.size() < 2 || s.words.size() > MAX_HEADING_WORDS || s.speaker != null) return false;
        if (!s.last().endsWith(".") || s.text().contains(",") || NOT_TITLES.contains(stem(s.first()))
                || key(s.last()).equals("later")) return false;
        for (String word : s.words) if (FINITE_VERBS.contains(key(word))) return false;
        return true;
    }

    /** Finds "Reasons to stay." and the lines that follow it. */
    private void markLists(List<Sentence> sentences) {
        for (int i = 0; i + 1 < sentences.size(); i++) {
            Sentence title = sentences.get(i);
            if (title.speaker != null) continue;
            splitAfterListTitle(sentences, i);
            if (!isListTitle(title.words)) continue;
            int end = i + 1;
            while (end < sentences.size() && isItem(sentences, i + 1, end)) end++;
            if (end - i <= 2) continue;
            boolean quoted = isSpeech(title, sentences.subList(i + 1, end));
            List<Sentence> items = items(sentences.subList(i + 1, end));
            if (quoted) for (Sentence item : items) quote(item);
            sentences.subList(i + 1, end).clear();
            sentences.addAll(i + 1, items);
            end = i + 1 + items.size();
            title.listTitle = true;
            title.words.set(title.words.size() - 1, clean(title.last()) + ":");
            if (end < sentences.size()) sentences.get(end).opensParagraph = true;
            i = end - 1;
        }
    }

    /** The recognizer may write "Reasons to stay: The weather is nice." */
    private static void splitAfterListTitle(List<Sentence> sentences, int i) {
        Sentence s = sentences.get(i);
        for (int w = 2; w + 1 < s.words.size() && w < MAX_LIST_TITLE_WORDS; w++) {
            boolean ends = s.words.get(w).endsWith(":")
                    || s.words.get(w).endsWith(",") && s.pauses.size() > w && s.pauses.get(w) >= MIN_PARAGRAPH_PAUSE;
            if (!ends || !isListTitle(s.words.subList(0, w + 1))) continue;
            sentences.add(i + 1, splitOff(s, w + 1));
            return;
        }
    }

    /** Cuts a sentence in two and returns the part that starts with the given word. */
    private static Sentence splitOff(Sentence s, int from) {
        Sentence rest = new Sentence();
        rest.start = s.start;
        rest.pause = s.pause;
        rest.words.addAll(s.words.subList(from, s.words.size()));
        rest.pauses.addAll(s.pauses.subList(from, s.pauses.size()));
        rest.words.set(0, TranscriptFormatter.capitalize(rest.first()));
        s.pause = s.pauses.get(from - 1);
        s.words.subList(from, s.words.size()).clear();
        s.pauses.subList(from, s.pauses.size()).clear();
        s.words.set(from - 1, clean(s.last()) + ".");
        return rest;
    }

    private static boolean isListTitle(List<String> words) {
        boolean genitive = LISTED_WITH_GENITIVE.contains(key(words.get(0)));
        if (words.size() < (genitive ? 2 : 3) || words.size() > MAX_LIST_TITLE_WORDS) return false;
        if (!words.get(words.size() - 1).matches(".*[.,:]")) return false;
        if (genitive && words.size() == 2 && !words.get(1).matches(".*[.:]")) return false;
        for (int i = 0; i < words.size() - 1; i++) if (words.get(i).matches(".*[,:]")) return false;
        int noun = LISTED.contains(key(words.get(0))) ? 0 : 1;
        if (!LISTED.contains(key(words.get(noun))) 
                || !genitive && !AFTER_LISTED.contains(key(words.get(noun + 1)))) return false;
        if (noun == 1 && (NOT_TITLES.contains(key(words.get(0))) || DETERMINERS.contains(key(words.get(0))))) return false;
        for (int i = 1; i < words.size(); i++) {
            String word = key(words.get(i));
            boolean asked = MODALS.contains(word) && key(words.get(i - 1)).matches("you|that"); // "Questions you should ask"
            if (FINITE_VERBS.contains(word) && !asked) return false;
        }
        return true;
    }

    /** Whether sentence i belongs to the list that starts at the first one. When in doubt, the list is over. */
    private boolean isItem(List<Sentence> sentences, int first, int i) {
        Sentence s = sentences.get(i);
        if (s.speaker != null || s.words.size() > MAX_ITEM_WORDS || isListTitle(s.words) || isRule(s)) return false;
        if (s.last().endsWith("?")) return true;
        if (i > first && sentences.get(i - 1).pause > 1.6 * usualPause(sentences.subList(first, i))) return false;
        String title = key(sentences.get(first - 1).first());
        if (INSTRUCTIONS.contains(title)) return isFragment(s, MAX_STATED_ITEM_WORDS);
        boolean onlyQuestions = i - first >= 2;
        for (Sentence before : sentences.subList(first, i)) onlyQuestions &= before.last().endsWith("?");
        if (onlyQuestions) return s.words.size() <= 2 && isFragment(s, 2); // "Go on."
        if (i + 1 < sentences.size() && isTag(s, sentences.get(i + 1))) return true;
        return !polish && addresses(s, i + 1 == sentences.size())
                || isFragment(s, polish ? MAX_POLISH_FRAGMENT_WORDS : MAX_FRAGMENT_WORDS);
    }

    /** "Trouble sleeping.", "Add the salt." */
    private boolean isFragment(Sentence s, int maxWords) {
        String opener = stem(s.first());
        if (s.words.size() > maxWords || DETERMINERS.contains(opener) || CONNECTIVES.contains(opener)
                || NOT_TITLES.contains(opener) && !opener.equals("go") || opener.equals("because")) return false;
        for (String word : s.words) {
            if (FINITE_VERBS.contains(key(word))) return false;
            if (polish && key(word).matches("się|nikt|.{2,}(ł|ła|ło|li|ły)")) return false; // "Matka płakała."
        }
        return true;
    }

    /** "Tell me more.", "I bet it hurt." But "I learned it later." is the narrator's. */
    private static boolean addresses(Sentence s, boolean recordingEnds) {
        int count = s.words.size();
        if (count > MAX_STATED_ITEM_WORDS || POINTS_BACK.contains(stem(s.first()))) return false;
        boolean found = key(s.last()).equals("you");
        for (int i = 0; i < Math.min(5, count); i++) {
            String word = key(s.words.get(i));
            if (i < 3 && !recordingEnds && (PAST.contains(word) || word.length() > 4 && word.endsWith("ed"))) return false;
            found |= word.equals("me") || i < 3 && (SPOKEN.contains(word) || word.equals("i"));
        }
        return found;
    }

    /** Whether the lines are things to say, which books put in quotation marks. */
    private boolean isSpeech(Sentence title, List<Sentence> lines) {
        if (key(title.first()).matches("questions|phrases|pytania|zwroty")) return true;
        for (int i = 0; i < lines.size(); i++) {
            Sentence s = lines.get(i);
            if (!s.last().endsWith("?") && (polish || !addresses(s, i + 1 == lines.size()))
                    && !(i + 1 < lines.size() && isTag(s, lines.get(i + 1)))) return false;
        }
        return true;
    }

    private static double usualPause(List<Sentence> sentences) {
        List<Double> pauses = new ArrayList<>();
        for (Sentence s : sentences) pauses.add(s.pause);
        Collections.sort(pauses);
        return pauses.get(pauses.size() / 2);
    }

    /** Lines of a list are told apart by pauses, because the recognizer guesses at their punctuation. */
    private List<Sentence> items(List<Sentence> sentences) {
        double usual = usualPause(sentences);
        List<Sentence> parts = new ArrayList<>();
        for (Sentence s : sentences) {
            Sentence rest = s;
            for (int w = 0; w + 1 < rest.words.size(); w++) {
                if (!rest.words.get(w).endsWith(",") || rest.pauses.get(w) < Math.max(LABEL_PAUSE, usual * ITEM_COMMA_RATIO)
                        || w < 1) continue;
                Sentence before = rest;
                rest = splitOff(before, w + 1);
                parts.add(before);
                w = -1;
            }
            parts.add(rest);
        }
        List<Sentence> items = new ArrayList<>();
        for (Sentence s : parts) {
            Sentence before = items.isEmpty() ? null : items.get(items.size() - 1);
            s.item = true;
            if (before == null || !sameItem(before, s, usual)) {
                items.add(s);
                continue;
            }
            if (OR.contains(key(s.first()))) {
                before.words.set(before.words.size() - 1, clean(before.last()) + ",");
                s.words.set(0, s.first().toLowerCase(Locale.ROOT));
            }
            before.words.addAll(s.words);
            before.pauses.addAll(s.pauses);
            before.pause = s.pause;
        }
        return items;
    }

    private static boolean sameItem(Sentence before, Sentence s, double usual) {
        if (OR.contains(key(s.first()))) return true;
        if (before.last().endsWith("?")) return false;
        return before.pause < usual * (isTag(before, s) ? 0.95 : ITEM_JOIN_RATIO);
    }

    /** "I built an app. Do you like it?" */
    private static boolean isTag(Sentence before, Sentence s) {
        return !before.last().endsWith("?") && s.last().endsWith("?") && s.words.size() <= 5 && s.speaker == null;
    }

    private void quote(Sentence s) {
        if (s.text().matches(".*[„“”].*")) return;
        s.words.set(0, openingQuote() + s.first());
        closeQuote(s);
    }

    /** In Polish the full stop goes after the closing quotation mark. */
    private void closeQuote(Sentence s) {
        String word = s.last();
        s.words.set(s.words.size() - 1, polish && word.endsWith(".")
                ? word.substring(0, word.length() - 1) + "”." : word + "”");
    }

    private static boolean isRule(Sentence s) {
        return s.words.size() > 4 && s.text().matches("(?i)rule of thumb[,:.]? .*")
                && !FINITE_VERBS.contains(key(s.words.get(3)))
                // "Rule of thumb estimates are often wrong."
                && (s.words.get(2).matches(".*[,:.]") || !FINITE_VERBS.contains(key(s.words.get(4))));
    }

    /** "Rule of thumb. Ideas come first." is one sentence. */
    private static void joinRules(List<Sentence> sentences) {
        for (int i = 0; i + 1 < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            Sentence next = sentences.get(i + 1);
            if (!s.text().equals("Rule of thumb.") || next.speaker != null) continue;
            s.words.addAll(next.words);
            s.pauses.addAll(next.pauses);
            s.pause = next.pause;
            sentences.remove(i + 1);
        }
    }

    /** "Rule of thumb ideas come first." is "Rule of thumb: Ideas come first." */
    private static void setOffRules(List<Sentence> sentences) {
        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            if (s.speaker != null || s.standsApart() || !isRule(s)) continue;
            s.words.set(2, "thumb:");
            s.words.set(3, TranscriptFormatter.capitalize(s.words.get(3)));
            s.rule = true;
        }
    }

    private static void markIntroductions(List<Sentence> sentences) {
        for (int i = 0; i + 1 < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            Sentence next = sentences.get(i + 1);
            s.introduces = next.speaker != null && s.speaker == null && !s.standsApart() && s.last().endsWith(".")
                    && (s.opensParagraph && s.words.size() <= MAX_INTRODUCTION_WORDS
                    || key(s.last()).equals(key(next.speaker)));
            if (s.introduces) s.words.set(s.words.size() - 1, clean(s.last()) + ":");
        }
    }

    /**
     * Puts what follows "I asked," or "She replied," in quotation marks. The quotation may take several
     * sentences: readers go through it in one breath and pause when it is over.
     *
     * @param pausesDiffer whether longer pauses stand out at all
     */
    private void quoteReportedSpeech(List<Sentence> sentences, boolean pausesDiffer) {
        boolean inTurn = false;
        for (int i = 0; i < sentences.size(); i++) {
            Sentence s = sentences.get(i);
            if (s.speaker != null || s.opensParagraph) inTurn = s.speaker != null;
            int from = inTurn || s.standsApart() ? -1 : reportedSpeech(s);
            if (from < 0) continue;
            int last = i;
            while (last + 1 < sentences.size() && !sentences.get(last + 1).opensParagraph
                    && !sentences.get(last + 1).standsApart()
                    && stillSpeaking(sentences.get(last), sentences.get(last + 1), pausesDiffer)
                    && reportedSpeech(sentences.get(last + 1)) < 0) last++;
            if (last - i >= MAX_QUOTED_SENTENCES) last = i; // no telling where it ends
            if (polish) s.words.set(from - 1, clean(s.words.get(from - 1)) + ":");
            s.words.set(from, openingQuote() + TranscriptFormatter.capitalize(s.words.get(from)));
            Sentence end = sentences.get(last);
            closeQuote(end);
            end.quoteEnds = true;
            for (int j = i; j < last; j++) sentences.get(j).quoteGoesOn = true;
            i = last;
        }
    }

    private boolean stillSpeaking(Sentence now, Sentence next, boolean pausesDiffer) {
        if (backToStory(next)) return false;
        if (polish) return pausesDiffer;
        if (now.last().endsWith("?")) return next.last().endsWith("?");
        for (String word : next.words) if (SPOKEN.contains(key(word))) return true;
        return next.text().matches("(.* )?I (mean|think|want|don’t)\\b.*");
    }

    /** "And he walked out." */
    private static boolean backToStory(Sentence s) {
        return s.words.size() > 1 && THEN.contains(key(s.first())) && SUBJECTS.contains(key(s.words.get(1)));
    }

    /** @return the index of the first word somebody is reported to have said, or -1 */
    private int reportedSpeech(Sentence s) {
        if (s.text().matches(".*[„“”].*") || !polish && s.text().contains(", that ")) return -1;
        for (int i = polish ? 0 : 1; i + 1 < s.words.size(); i++) {
            if (!s.words.get(i).matches(".*[,:]")) continue;
            String next = key(s.words.get(i + 1));
            boolean capital = Character.isUpperCase(s.words.get(i + 1).codePointAt(0));
            if (polish) {
                if (POLISH_SAYING.contains(key(s.words.get(i))) && capital) return i + 1;
                continue;
            }
            int verb = i >= 2 && OBJECTS.contains(key(s.words.get(i))) ? i - 1 : i; // "she told me,"
            if (!SAYING.contains(key(s.words.get(verb)))) continue;
            String subject = s.words.get(verb - 1);
            boolean somebody = SUBJECTS.contains(key(subject)) || Character.isUpperCase(subject.codePointAt(0))
                    || verb >= 2 && DETERMINERS.contains(key(s.words.get(verb - 2)));
            boolean aside = verb >= 2 && ASIDES.contains(key(s.words.get(verb - 2))); // "as I said,"
            // "The plan, the author explained, is simple."
            boolean inserted = verb >= 3 && s.words.get(verb - 3).endsWith(",") && !SUBJECTS.contains(key(subject))
                    && DETERMINERS.contains(key(s.words.get(verb - 2))) && !CLAUSE_OPENERS.contains(key(s.first()))
                    || FINITE_VERBS.contains(next) && !s.last().endsWith("?");
            if (somebody && !aside && !inserted && !NOT_SAID.contains(next) && !next.endsWith("ly") && !next.endsWith("ing")) {
                return i + 1;
            }
        }
        return -1;
    }

    /**
     * Readers may pause after every sentence, so pauses alone don't show where paragraphs begin.
     * Weighs them against what the sentences open with and how long book paragraphs usually are,
     * and picks the best division of each stretch of plain text.
     */
    private void groupIntoParagraphs(List<Sentence> sentences) {
        double mean = 0;
        double deviation = 0;
        for (Sentence s : sentences) mean += logPause(s) / sentences.size();
        for (Sentence s : sentences) deviation += Math.pow(logPause(s) - mean, 2) / sentences.size();
        deviation = Math.max(0.25, Math.sqrt(deviation));
        int answers = 0;
        for (int i = 1; i < sentences.size(); i++) if (answers(sentences.get(i - 1), sentences.get(i))) answers++;
        boolean conversation = answers >= MIN_ANSWERS;

        int from = 0;
        while (from < sentences.size()) {
            Sentence first = sentences.get(from);
            int to = from + 1;
            if (first.standsApart() || first.rule) {
                first.opensParagraph = true;
                from = to;
                continue;
            }
            while (to < sentences.size() && sentences.get(to).speaker == null && !sentences.get(to).standsApart()
                    && !sentences.get(to).rule
                    && !(sentences.get(to).introduces && sentences.get(to).opensParagraph)
                    && !(first.speaker != null && sentences.get(to).opensParagraph)) to++;
            if (first.speaker == null) group(sentences.subList(from, to), mean, deviation, conversation);
            else for (Sentence s : sentences.subList(from + 1, to)) s.opensParagraph = false;
            from = to;
        }
    }

    private static boolean answers(Sentence question, Sentence answer) {
        return question.pause >= MIN_PARAGRAPH_PAUSE && question.last().endsWith("?") && !answer.last().endsWith("?");
    }

    private void group(List<Sentence> run, double mean, double deviation, boolean conversation) {
        int count = run.size();
        double[] best = new double[count + 1]; // the score of the best division of the first n sentences
        int[] previous = new int[count + 1];
        double[] breaks = new double[count];
        for (int i = 1; i < count; i++) {
            Sentence before = run.get(i - 1);
            Sentence after = run.get(i);
            // In a conversation, questions and answers stand apart.
            boolean turn = conversation && before.pause >= MIN_PARAGRAPH_PAUSE
                    && before.last().endsWith("?") != after.last().endsWith("?");
            breaks[i] = turn ? TURN_SCORE : breakScore(before, after, mean, deviation);
        }
        for (int end = 1; end <= count; end++) {
            best[end] = Double.NEGATIVE_INFINITY;
            int words = 0;
            for (int start = end - 1; start >= 0; start--) {
                words += run.get(start).words.size();
                double score = best[start] - lengthCost(words, end - start)
                        + breaks[start];
                if (score > best[end]) {
                    best[end] = score;
                    previous[end] = start;
                }
            }
        }
        for (Sentence s : run) s.opensParagraph = false;
        for (int end = count; end > 0; end = previous[end]) run.get(previous[end]).opensParagraph = true;
    }

    private static double lengthCost(int words, int sentences) {
        double ratio = Math.log((double) words / PARAGRAPH_WORDS);
        return ratio * ratio * (ratio < 0 ? 0.8 : 1.6) + (sentences == 1 && words < 20 ? 0.5 : 0);
    }

    /** How well a new paragraph fits between two sentences. */
    private double breakScore(Sentence before, Sentence after, double mean, double deviation) {
        if (before.quoteGoesOn) return -10;
        double score = Math.max(-1.5, Math.min(2.5, (logPause(before) - mean) / deviation));
        String opener = stem(after.first());
        String openers = after.words.size() > 1 ? opener + " " + key(after.words.get(1)) : opener;
        Set<String> continues = polish ? POLISH_CONTINUES : CONTINUES;
        if (TURNS.contains(opener) || TURNS.contains(openers)) return score + 1.5;
        if (continues.contains(opener) || continues.contains(openers)) score -= 1.2;
        else if ((polish ? POLISH_REFERS_BACK : REFERS_BACK).contains(opener)) score -= 0.4;
        if (OPENS.contains(opener)) score += 0.6;
        if (after.text().matches("\\S+\\?")) score -= 1.5; // "What?"
        else if (after.words.size() <= 3) score -= 0.8; // an afterthought, like "Dig."
        if (before.last().endsWith("?")) score -= after.last().endsWith("?") ? 1.5 : 0.5;
        if (before.quoteEnds) score -= after.quoteGoesOn || after.quoteEnds ? 2 : 0.8; // an answer
        return score;
    }

    private static double logPause(Sentence s) {
        return Math.log(Math.max(0.1, Math.min(MAX_COMPARED_PAUSE * 1.5, s.pause)));
    }

    private List<Block> blocks(List<Sentence> sentences) {
        List<Block> blocks = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        String speaker = null;
        double start = 0;
        for (Sentence s : sentences) {
            if (s.opensParagraph || s.speaker != null || s.standsApart()) {
                add(blocks, speaker, text, start);
                speaker = s.speaker;
                start = s.start;
                if (s.heading) {
                    blocks.add(new Block(Kind.HEADING, null, clean(s.text()), s.start));
                    continue;
                }
                if (s.listTitle || s.item) {
                    blocks.add(new Block(s.item ? Kind.ITEM : Kind.SUBHEADING, null, s.text(), s.start));
                    continue;
                }
            }
            if (text.length() > 0) text.append(' ');
            text.append(s.text());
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

    /** "That’s" counts as "that". */
    private static String stem(String text) {
        return key(text).replaceAll("’(s|re|ve|ll|d|m)$", "");
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }
}
