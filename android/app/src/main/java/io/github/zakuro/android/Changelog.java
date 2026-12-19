package io.github.zakuro.android;

import android.content.Context;
import android.graphics.Paint;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BulletSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineHeightSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A release's notes (the flat Markdown they are written in) as compact text for the update window. */
final class Changelog {
    enum Kind { HEADING, TITLE, BULLET, TEXT }

    /** A line of the notes; its text is in runs, every second one bold. */
    static final class Line {
        final Kind kind;
        /** How deep a bullet is nested, from 0. */
        final int depth;
        final String[] runs;

        Line(Kind kind, int depth, String text) {
            this.kind = kind;
            this.depth = depth;
            String plain = text.replaceAll("\\[([^\\]]*)]\\([^)]*\\)", "$1").replace("`", "");
            runs = plain.split("\\*\\*", -1);
            for (int i = 0; i < runs.length; i++) runs[i] = runs[i].replace("*", "");
        }
    }

    private static final Pattern HEADING = Pattern.compile("#+\\s*(.*)");
    /** A line that is bold from end to end: the name of a group of changes. */
    private static final Pattern TITLE = Pattern.compile("\\*\\*([^*]+)\\*\\*");
    private static final Pattern BULLET = Pattern.compile("(\\s*)[-*] (.*)");
    private static final int SPACES_PER_LEVEL = 2;

    private static final float HEADING_SIZE = 1.2f;
    private static final int HEADING_GAP_DP = 14, TITLE_GAP_DP = 8, BULLET_GAP_ABOVE_DP = 2;
    private static final int INDENT_DP = 12, BULLET_GAP_DP = 7, BULLET_RADIUS_DP = 2;

    private Changelog() { }

    /** The notes' lines, without the blank ones and the download's hash. */
    static List<Line> lines(String notes) {
        List<Line> out = new ArrayList<>();
        for (String raw : (notes == null ? "" : notes).split("\\r?\\n")) {
            String line = raw.replaceFirst("\\s+$", "");
            if (line.isEmpty() || ExaltUpdater.SHA256.matcher(line).find()) continue;
            Matcher heading = HEADING.matcher(line), title = TITLE.matcher(line), bullet = BULLET.matcher(line);
            if (heading.matches()) out.add(new Line(Kind.HEADING, 0, heading.group(1)));
            else if (title.matches()) out.add(new Line(Kind.TITLE, 0, title.group(1)));
            else if (bullet.matches()) out.add(new Line(Kind.BULLET, bullet.group(1).length() / SPACES_PER_LEVEL, bullet.group(2)));
            else out.add(new Line(Kind.TEXT, 0, line.trim()));
        }
        return out;
    }

    /** Adds the notes to text, each line a paragraph of its own. */
    static void append(Context c, SpannableStringBuilder text, String notes) {
        for (Line line : lines(notes)) {
            if (text.length() > 0) text.append('\n');
            int start = text.length();
            boolean named = line.kind == Kind.HEADING || line.kind == Kind.TITLE;
            for (int i = 0; i < line.runs.length; i++) {
                int from = text.length();
                text.append(line.runs[i]);
                if (named || i % 2 == 1) span(text, new TypefaceSpan(Glass.font(c, line.kind == Kind.HEADING ? Glass.BOLD : Glass.SEMIBOLD)), from);
            }
            if (line.kind == Kind.HEADING) span(text, new RelativeSizeSpan(HEADING_SIZE), start);
            if (line.kind == Kind.BULLET) {
                span(text, new LeadingMarginSpan.Standard(Glass.dp(c, INDENT_DP) * line.depth), start);
                span(text, new BulletSpan(Glass.dp(c, BULLET_GAP_DP), Glass.look(c).muted, Glass.dp(c, BULLET_RADIUS_DP)), start);
            }
            int gap = line.kind == Kind.HEADING ? HEADING_GAP_DP : line.kind == Kind.BULLET ? BULLET_GAP_ABOVE_DP : TITLE_GAP_DP;
            span(text, new GapAbove(Glass.dp(c, gap)), start);
        }
    }

    private static void span(SpannableStringBuilder text, Object what, int start) {
        if (start < text.length()) text.setSpan(what, start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** Room above a paragraph's first line, in place of a blank line. */
    private static final class GapAbove implements LineHeightSpan {
        private final int px;
        private int ascent, top;

        GapAbove(int px) { this.px = px; }

        @Override public void chooseHeight(CharSequence text, int start, int end, int spanStartY, int lineHeight, Paint.FontMetricsInt metrics) {
            if (start == ((Spanned) text).getSpanStart(this)) {
                ascent = metrics.ascent;
                top = metrics.top;
                metrics.ascent -= px;
                metrics.top -= px;
            } else { // a wrapped line is handed the first one's metrics, gap and all
                metrics.ascent = ascent;
                metrics.top = top;
            }
        }
    }
}
