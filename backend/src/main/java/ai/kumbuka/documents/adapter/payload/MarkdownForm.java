/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.BodyViolation;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * The form of a section body (REA-0001 S6, the sections concept, section 2:
 * Markdown is enforced; binary content, HTML and scripts do not go into a
 * section): CommonMark with the table extension of GFM, parsed by
 * commonmark-java. A body is refused, never cleaned: every {@code HtmlBlock}
 * and every {@code HtmlInline} of the syntax tree is a violation, and so is
 * every control character from U+0000 to U+001F but tab, line feed and
 * carriage return, and U+007F. Any other text is Markdown, since CommonMark
 * gives every text a reading; the parser holds no state between calls.
 *
 * <p>The check is a form check of the adapters (C1.2), decided before the scope
 * is looked at, after the bound of the body in bytes.
 */
final class MarkdownForm {

    private static final Parser PARSER = Parser.builder().extensions(List.of(TablesExtension.create())).build();

    private MarkdownForm() {
    }

    /** The first violation of {@code body}, the control characters first; empty where it is Markdown a section takes. */
    static Optional<BodyViolation> violation(String body) {
        for (int at = 0; at < body.length(); at++) {
            char character = body.charAt(at);
            if ((character < 0x20 && character != '\t' && character != '\n' && character != '\r')
                    || character == 0x7F) {
                return Optional.of(BodyViolation.CONTROL_CHARACTER);
            }
        }
        RawHtml found = new RawHtml();
        Node document = PARSER.parse(body);
        document.accept(found);
        return Optional.ofNullable(found.violation);
    }

    /** Finds the first raw HTML of a syntax tree, in the order of the tree. */
    private static final class RawHtml extends AbstractVisitor {

        private @Nullable BodyViolation violation;

        @Override
        public void visit(HtmlBlock block) {
            if (violation == null) {
                violation = BodyViolation.HTML_BLOCK;
            }
        }

        @Override
        public void visit(HtmlInline inline) {
            if (violation == null) {
                violation = BodyViolation.HTML_INLINE;
            }
        }
    }
}
