/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.ChoiceValue;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.FieldDeclaration;
import ai.kumbuka.documents.domain.Folders;
import ai.kumbuka.documents.domain.MetaSchema;
import ai.kumbuka.documents.domain.SchemaDraft;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.FolderDeclaring;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The form of {@code folder_declare} (C1.2, C1.3; REA-0002 S2, stage (a)),
 * decided before any scope is looked at. The scope and the folder of the
 * path in their grammar ({@code ADDRESS_MALFORMED}); no parameter in the
 * query; the body {@code {"title", "purpose", "fields"}}, all three required,
 * and {@code "selector"}, optional, the new selector of a rename: a further
 * member with a value is {@code ARGUMENT_UNKNOWN}, naming the four under
 * {@code accepts}, a member of {@code null} is absent (C7.4), an absent
 * required member {@code ARGUMENT_MISSING}, naming every absent one. The
 * title and the purpose take the bounds of folder_create; the selector the
 * selector grammar and none of {@code admin} and {@code trash}
 * ({@code ARGUMENT_INVALID}); that {@code default} or a selector the scope
 * carries is occupied is an object rule, decided later.
 *
 * <p>{@code fields} is an object from the field name to the field
 * declaration, at most {@value SchemaDraft#FIELDS_MAXIMUM} fields, each name
 * {@code [a-z][a-z0-9_]{0,62}}; else {@code ARGUMENT_INVALID} naming
 * {@code fields}, never the name. A field declaration is an object
 * ({@code fields.<name>}); its {@code type} a text, required; a member the
 * meta-schema does not admit at that type ({@link MetaSchema#admits}) --
 * {@code choices} at a type other than choice, {@code target} at a type other
 * than the references -- is {@code ARGUMENT_UNKNOWN}, naming under
 * {@code accepts} the paths of the members it admits there; a member the
 * meta-schema requires where it admits it ({@link MetaSchema#required}, the
 * values of a choice) is {@code ARGUMENT_MISSING} where it is absent.
 * {@code many}, {@code required}, {@code acyclic} and {@code resolution} are
 * booleans, {@code description} a text of 1 to
 * {@value FieldDeclaration#DESCRIPTION_MAXIMUM} characters, {@code maintained}
 * {@code caller} or {@code machine}; {@code choices} a list of 1 to
 * {@value FieldDeclaration#CHOICES_MAXIMUM} values, each {@code {"name",
 * "description"?}}, its name 1 to {@value ChoiceValue#NAME_MAXIMUM}
 * characters without a control character and without a leading or a
 * trailing blank, once per field; {@code target} a list of at most
 * {@value FieldDeclaration#TARGETS_MAXIMUM} selectors in the selector grammar,
 * each once; {@code inverse} a field name. Each refusal names the path of
 * what it refuses ({@code fields.status.choices}, an element with its index,
 * {@code fields.status.choices[2].name}) and never a value a caller sent. The
 * first refusal ends the check. The types against the catalogue of the build
 * and the compatibility of the modifiers are the next two stages
 * ({@code domain.SchemaCompatibility}).
 */
public final class DeclarationForm {

    /** The member of the body that names the title. */
    public static final String TITLE = "title";

    /** The member of the body that names the purpose. */
    public static final String PURPOSE = "purpose";

    /** The member of the body that names the fields. */
    public static final String FIELDS = "fields";

    /** The member of the body that names the new selector of a rename. */
    public static final String SELECTOR = "selector";

    /** The members of the body, in their declared order. */
    public static final List<String> MEMBERS = List.of(TITLE, PURPOSE, FIELDS, SELECTOR);

    private static final List<String> REQUIRED = List.of(TITLE, PURPOSE, FIELDS);

    /** The form of a field name, and of the name of an inverse. */
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    private static final String TYPE = "type";
    private static final String MAINTAINED = "maintained";
    private static final String CHOICES = "choices";
    private static final String TARGET = "target";
    private static final String INVERSE = "inverse";
    private static final String NAME_MEMBER = "name";
    private static final String DESCRIPTION = "description";
    private static final List<String> CHOICE_MEMBERS = List.of(NAME_MEMBER, DESCRIPTION);

    private DeclarationForm() {
    }

    /**
     * The arguments of {@code folder_declare} of the folder {@code folder} of
     * {@code scope}, from the parameters of the query of its request, the
     * members of its body and the conflict token of {@code If-Match}.
     */
    public static FolderDeclaring folderDeclare(String scope, String folder, Map<String, List<String>> query,
                                                Map<String, Object> members, Optional<String> conflictToken) {
        String target = AddressParser.scope(scope);
        String selector = AddressParser.folder(folder);
        if (!query.isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, MEMBERS);
        }
        admitted(members.entrySet(), MEMBERS::contains, MEMBERS);
        List<String> missing = REQUIRED.stream().filter(name -> members.get(name) == null).toList();
        if (!missing.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, missing);
        }
        String title = bounded(members.get(TITLE), DocumentDraft.TITLE_MAXIMUM, TITLE);
        String purpose = bounded(members.get(PURPOSE), DocumentDraft.PURPOSE_MAXIMUM, PURPOSE);
        Optional<String> renamed = renamed(members.get(SELECTOR));
        return new FolderDeclaring(target, selector, new SchemaDraft(title, purpose, renamed,
            fields(members.get(FIELDS))), conflictToken);
    }

    /** The new selector of a rename, where the body sends one, in the selector grammar and none of the reserved. */
    private static Optional<String> renamed(@Nullable Object value) {
        if (value == null) {
            return Optional.empty();
        }
        if (!(value instanceof String text) || !AddressParser.isFolder(text) || Folders.reserved(text)) {
            throw invalid(SELECTOR);
        }
        return Optional.of(text);
    }

    /** The fields of the declaration, {@code value} the member {@code fields} as sent. */
    private static List<FieldDeclaration> fields(@Nullable Object value) {
        if (!(value instanceof Map<?, ?> fields) || fields.size() > SchemaDraft.FIELDS_MAXIMUM) {
            throw invalid(FIELDS);
        }
        MetaSchema meta = MetaSchema.current();
        List<FieldDeclaration> declared = new ArrayList<>();
        for (Map.Entry<?, ?> field : fields.entrySet()) {
            if (!(field.getKey() instanceof String name) || !NAME.matcher(name).matches()) {
                throw invalid(FIELDS);
            }
            declared.add(field(name, field.getValue(), meta));
        }
        return declared;
    }

    /** The field {@code name} of the declaration, {@code value} its declaration as sent. */
    private static FieldDeclaration field(String name, Object value, MetaSchema meta) {
        String path = FIELDS + "." + name;
        if (!(value instanceof Map<?, ?> sent)) {
            throw invalid(path);
        }
        String type = type(sent.get(TYPE), path);
        admitted(sent.entrySet(), member -> member instanceof String named && meta.admits(named, type),
            meta.members(type).stream().map(admitted -> path + "." + admitted).toList());
        for (String admitted : meta.members(type)) {
            if (meta.required(admitted) && sent.get(admitted) == null) {
                throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(path + "." + admitted));
            }
        }
        boolean many = flag(sent, "many", path);
        boolean required = flag(sent, "required", path);
        Optional<String> description = sent.get(DESCRIPTION) == null ? Optional.empty()
            : Optional.of(bounded(sent.get(DESCRIPTION), FieldDeclaration.DESCRIPTION_MAXIMUM,
                path + "." + DESCRIPTION));
        String maintained = maintained(sent.get(MAINTAINED), path);
        List<ChoiceValue> choices = sent.get(CHOICES) == null ? List.of() : choices(sent.get(CHOICES),
            path + "." + CHOICES);
        List<String> target = sent.get(TARGET) == null ? List.of() : target(sent.get(TARGET), path + "." + TARGET);
        return new FieldDeclaration(name, type, many, required, description, maintained, choices, target,
            inverse(sent.get(INVERSE), path), flag(sent, "acyclic", path), flag(sent, "resolution", path));
    }

    /** The type of the field at {@code path}: required, a text. */
    private static String type(@Nullable Object value, String path) {
        if (value == null) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(path + "." + TYPE));
        }
        if (!(value instanceof String type)) {
            throw invalid(path + "." + TYPE);
        }
        return type;
    }

    /**
     * Refuses with {@code ARGUMENT_UNKNOWN}, naming {@code accepts}, a member
     * of {@code members} with a value that {@code admits} does not take; a
     * member of {@code null} is absent (C7.4).
     */
    private static void admitted(Collection<? extends Map.Entry<?, ?>> members, Predicate<Object> admits,
                                 List<String> accepts) {
        for (Map.Entry<?, ?> member : members) {
            if (member.getValue() != null && !admits.test(member.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, accepts);
            }
        }
    }

    /** Who maintains the value of the field at {@code path}: {@code caller} where absent. */
    private static String maintained(@Nullable Object value, String path) {
        if (value == null) {
            return FieldDeclaration.CALLER;
        }
        if (!FieldDeclaration.CALLER.equals(value) && !FieldDeclaration.MACHINE.equals(value)) {
            throw invalid(path + "." + MAINTAINED);
        }
        return (String) value;
    }

    /** The name of the paired inverse of the field at {@code path}, where it names one: a field name. */
    private static Optional<String> inverse(@Nullable Object value, String path) {
        if (value == null) {
            return Optional.empty();
        }
        if (!(value instanceof String text) || !NAME.matcher(text).matches()) {
            throw invalid(path + "." + INVERSE);
        }
        return Optional.of(text);
    }

    /** The values of a choice at {@code path}. */
    private static List<ChoiceValue> choices(Object value, String path) {
        if (!(value instanceof List<?> sent) || sent.isEmpty() || sent.size() > FieldDeclaration.CHOICES_MAXIMUM) {
            throw invalid(path);
        }
        List<ChoiceValue> choices = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int index = 0; index < sent.size(); index++) {
            choices.add(choice(sent.get(index), path + "[" + index + "]", names));
        }
        return List.copyOf(choices);
    }

    /**
     * The value of a choice at {@code element}, {@code value} as sent, its
     * name not among {@code names}, the names before it, which it joins.
     */
    private static ChoiceValue choice(@Nullable Object value, String element, Set<String> names) {
        if (!(value instanceof Map<?, ?> choice)) {
            throw invalid(element);
        }
        admitted(choice.entrySet(), CHOICE_MEMBERS::contains,
            CHOICE_MEMBERS.stream().map(admitted -> element + "." + admitted).toList());
        if (choice.get(NAME_MEMBER) == null) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(element + "." + NAME_MEMBER));
        }
        if (!(choice.get(NAME_MEMBER) instanceof String name) || !choiceName(name) || !names.add(name)) {
            throw invalid(element + "." + NAME_MEMBER);
        }
        Optional<String> description = choice.get(DESCRIPTION) == null ? Optional.empty()
            : Optional.of(bounded(choice.get(DESCRIPTION), FieldDeclaration.DESCRIPTION_MAXIMUM,
                element + "." + DESCRIPTION));
        return new ChoiceValue(name, description);
    }

    /** The target folders at {@code path}, by their selectors. */
    private static List<String> target(Object value, String path) {
        if (!(value instanceof List<?> sent) || sent.size() > FieldDeclaration.TARGETS_MAXIMUM) {
            throw invalid(path);
        }
        List<String> target = new ArrayList<>();
        for (int index = 0; index < sent.size(); index++) {
            if (!(sent.get(index) instanceof String selector) || !AddressParser.isFolder(selector)
                    || target.contains(selector)) {
                throw invalid(path + "[" + index + "]");
            }
            target.add(selector);
        }
        return List.copyOf(target);
    }

    /** Whether {@code name} is the name of a value of a choice: 1 to 200 characters, no control, no blank at an end. */
    private static boolean choiceName(String name) {
        return !name.isEmpty() && name.length() <= ChoiceValue.NAME_MAXIMUM
            && name.codePoints().noneMatch(Character::isISOControl) && name.strip().equals(name);
    }

    /** The boolean member {@code name} of {@code sent}, false where absent, else {@code ARGUMENT_INVALID}. */
    private static boolean flag(Map<?, ?> sent, String name, String path) {
        Object value = sent.get(name);
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean flag)) {
            throw invalid(path + "." + name);
        }
        return flag;
    }

    /** A text of 1 to {@code maximum} characters, not blank and without U+0000, else {@code ARGUMENT_INVALID}. */
    private static String bounded(@Nullable Object value, int maximum, String path) {
        if (!(value instanceof String text) || !ArgumentForm.holds(text, maximum)) {
            throw invalid(path);
        }
        return text;
    }

    private static SurfaceException invalid(String path) {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(path));
    }
}
