package com.carepath.portal;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import com.carepath.pdf.PrintableText;
import com.carepath.review.ReviewState;
import com.carepath.web.dto.PortalAnswer;
import com.carepath.web.dto.PortalCorrection;
import com.carepath.web.dto.PortalReview;
import com.carepath.web.dto.PortalVisitResponse;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * The page of the patient's PDF. It is built as a tree, never as markup, so what a clinic or the patient
 * typed can only ever be text. Each line of it has its own direction ({@code dir="auto"}), so an English
 * note in an Arabic file, or an Arabic dose under an English line, keeps its order.
 */
final class HistoryDocument {

    private static final String STYLE = read("/pdf/history.css");
    private static final String SEPARATOR = " · ";

    private final Document page;
    private final HistoryLabels labels;
    private final IntPredicate hasGlyph;
    /** Whether a character that couldn't be printed left its mark. */
    private boolean marked;

    private HistoryDocument(Document page, HistoryLabels labels, IntPredicate hasGlyph) {
        this.page = page;
        this.labels = labels;
        this.hasGlyph = hasGlyph;
    }

    static Document of(PortalHistory history, PdfLanguage language, LocalDate today, IntPredicate hasGlyph) {
        try {
            Document page = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
            new HistoryDocument(page, HistoryLabels.of(language), hasGlyph).build(history, language, today);
            return page;
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void build(PortalHistory history, PdfLanguage language, LocalDate today) {
        Element html = page.createElement("html");
        html.setAttribute("lang", language == PdfLanguage.AR ? "ar" : "en");
        html.setAttribute("dir", language.rightToLeft() ? "rtl" : "ltr");
        page.appendChild(html);
        Element head = add(html, "head", null);
        label(add(head, "title", null), "CarePath");
        label(add(head, "style", null), STYLE);

        Element body = add(html, "body", null);
        pageNumber(body);
        // On every page after the first: a sheet that comes loose still says whose it is.
        patient(body, "div", "whose", history);
        Element top = add(body, "div", "top");
        label(add(top, "span", "copy"), labels.copy() + SEPARATOR + labels.date(today));
        label(add(top, "span", "brand"), "CarePath");
        patient(body, "h1", null, history);
        if (history.visits().isEmpty()) {
            label(add(body, "p", null), labels.nothing());
        } else {
            label(add(body, "p", "counts"), labels.counts(history.visits().size(), history.clinics()));
        }
        history.visits().forEach(visit -> visit(body, visit));
        label(add(body, "p", "not-covered"), labels.notCovered());
        if (marked) {
            label(add(body, "p", "marks"), PrintableText.MISSING + " " + labels.marks());
        }
    }

    /** Stands at the foot of every page. In a style sheet's {@code content} Arabic would print backwards. */
    private void pageNumber(Element body) {
        Element foot = add(body, "div", "foot");
        label(foot, labels.page() + " ");
        add(foot, "span", "page");
        label(foot, " " + labels.pageOf() + " ");
        add(foot, "span", "pages");
    }

    private void patient(Element body, String tag, String cssClass, PortalHistory history) {
        String name = readable(history.patientName());
        if (name == null && history.birthDate() == null) {
            return;
        }
        Element line = add(body, tag, cssClass);
        if (name != null) {
            written(line, "span", null, name);
        }
        if (history.birthDate() != null) {
            label(line, (name == null ? "" : SEPARATOR) + labels.born() + " " + labels.date(history.birthDate()));
        }
    }

    private void visit(Element body, PortalVisitResponse visit) {
        Element block = add(body, "div", "visit");
        Element line = add(block, "p", "meta");
        label(line, labels.dateTime(visit.visitDatetime()));
        next(line, SEPARATOR, visit.clinic());
        doctor(line, visit.doctorName(), visit.doctorSpecialty());
        content(block, visit.diagnosis(), visit.notes(), visit.correctionReason(), visit.review());
        visit.corrections().forEach(correction -> correction(block, correction));
    }

    private void correction(Element visit, PortalCorrection correction) {
        Element block = add(visit, "div", "correction");
        Element line = add(block, "p", "meta");
        label(line, labels.corrected() + SEPARATOR + labels.dateTime(correction.createdAt()));
        doctor(line, correction.doctorName(), correction.doctorSpecialty());
        content(block, correction.diagnosis(), correction.notes(), correction.reason(), correction.review());
    }

    private void doctor(Element line, String name, String specialty) {
        boolean named = next(line, SEPARATOR, name);
        next(line, named ? labels.comma() + " " : SEPARATOR, specialty);
    }

    /** The next part of a line with its separator, or neither. */
    private boolean next(Element line, String separator, String raw) {
        String text = readable(raw);
        if (text != null) {
            label(line, separator);
            written(line, "span", null, text);
        }
        return text != null;
    }

    /** What one version says, and what the patient said about it. */
    private void content(Element block, String diagnosis, String notes, String reason, PortalReview review) {
        paragraph(block, "diagnosis", diagnosis);
        labelled(block, labels.notes(), notes);
        labelled(block, labels.correctionReason(), reason);
        if (review != null && review.state() == ReviewState.DISPUTED) {
            report(block, review);
        }
    }

    private void report(Element version, PortalReview review) {
        Element block = add(version, "div", "report");
        label(add(block, "p", "report-head"), labels.reported());
        if (review.reason() != null) {
            label(add(block, "p", null), labels.reason(review.reason()));
        }
        paragraph(block, null, review.detail());
        for (PortalAnswer answer : review.answers()) {
            label(add(block, "p", "report-head"),
                    labels.answered() + SEPARATOR + labels.dateTime(answer.createdAt()));
            paragraph(block, null, answer.body());
        }
    }

    /** The label stands on its own line, because the text below it may read the other way. */
    private void labelled(Element block, String label, String raw) {
        String text = readable(raw);
        if (text != null) {
            label(add(block, "p", "label"), label + ":");
            lines(add(block, "p", null), text);
        }
    }

    private void paragraph(Element block, String cssClass, String raw) {
        String text = readable(raw);
        if (text != null) {
            lines(add(block, "p", cssClass), text);
        }
    }

    /** What can be printed of a typed text, or null when there is nothing to see: the library can't print that. */
    private String readable(String raw) {
        String text = PrintableText.clean(raw, hasGlyph);
        if (text.isBlank()) {
            return null;
        }
        marked |= marks(text) > marks(raw);
        return text;
    }

    private static int marks(String text) {
        return text.split(Pattern.quote(PrintableText.MISSING), -1).length;
    }

    private Element add(Element parent, String tag, String cssClass) {
        Element element = page.createElement(tag);
        if (cssClass != null) {
            element.setAttribute("class", cssClass);
        }
        parent.appendChild(element);
        return element;
    }

    private void label(Element element, String text) {
        element.appendChild(page.createTextNode(text));
    }

    /** A block for each line, because the library gives a block one direction, from its first word. */
    private void lines(Element paragraph, String text) {
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                add(paragraph, "div", "blank");
            } else {
                written(paragraph, "div", null, line);
            }
        }
    }

    /** Text that a clinic or the patient typed, as {@link #readable} gives it. */
    private void written(Element parent, String tag, String cssClass, String text) {
        Element element = add(parent, tag, cssClass);
        element.setAttribute("dir", "auto");
        element.appendChild(page.createTextNode(text));
    }

    private static String read(String resource) {
        try (InputStream in = HistoryDocument.class.getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
