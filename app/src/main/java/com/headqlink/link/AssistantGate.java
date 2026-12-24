package com.headqlink.link;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Die Sperre vor jeder Aktion des Assistenten: ein Anruf oder Fahrzeugbefehl liegt hier nur bereit. Ausgeführt wird er
 * erst, wenn der Nutzer ihn antippt oder «Ja» sagt; das entscheidet die App, nie das Sprachmodell. Höchstens eine Aktion
 * wartet, sie verfällt nach VALID_MS und lässt sich nur einmal abholen.
 */
final class AssistantGate {
    static final long VALID_MS = 45_000;

    enum Answer { YES, NO, OTHER }

    static final class Pending {
        /** Genau eines von beiden ist gesetzt. */
        final PhoneBook.Entry contact;
        final CarCommand command;
        final long untilMs;

        private Pending(PhoneBook.Entry contact, CarCommand command, long untilMs) {
            this.contact = contact;
            this.command = command;
            this.untilMs = untilMs;
        }
    }

    private Pending pending;

    /**
     * Was der Assistent vorschlagen darf. Bewusst eine Liste des Erlaubten: Entriegeln, Kofferraum, Fenster und Ladekabel
     * bleiben gesperrt, und ein neuer Befehl ist es, bis er hier steht.
     */
    static boolean allowed(CarCommand.Kind kind) {
        switch (kind) {
            case LOCK:
            case CLIMATE_ON:
            case CLIMATE_OFF:
            case DEFROST:
            case FIND:
                return true;
            default:
                return false;
        }
    }

    synchronized boolean propose(CarCommand command, long nowMs) {
        if (!allowed(command.kind)) return false;
        pending = new Pending(null, command, nowMs + VALID_MS);
        return true;
    }

    synchronized void propose(PhoneBook.Entry contact, long nowMs) {
        pending = new Pending(contact, null, nowMs + VALID_MS);
    }

    /** Was gerade auf die Bestätigung wartet, oder null. */
    synchronized Pending current(long nowMs) {
        if (pending != null && nowMs >= pending.untilMs) pending = null;
        return pending;
    }

    /** Bestätigt: gibt p genau einmal heraus. null, wenn p verfallen, abgebrochen oder durch eine andere Aktion ersetzt ist. */
    synchronized Pending take(Pending p, long nowMs) {
        if (p == null || current(nowMs) != p) return null;
        pending = null;
        return p.command != null && !allowed(p.command.kind) ? null : p;
    }

    synchronized void cancel() {
        pending = null;
    }

    /** Nur eine Antwort, die ganz aus «Ja» oder «Nein» besteht, zählt; alles andere bestätigt nichts. */
    static Answer answer(String said, String yes, String no) {
        String t = norm(said);
        if (matches(t, no)) return Answer.NO;
        return matches(t, yes) ? Answer.YES : Answer.OTHER;
    }

    private static boolean matches(String t, String words) {
        if (t.isEmpty()) return false;
        for (String w : words.split("\\|")) if (t.equals(norm(w))) return true;
        return false;
    }

    /** «das zweite», «Nummer 2»: der Platz in der Liste ab 0, oder -1. words: je Platz «zwei|zweite», mit ; getrennt. */
    static int pick(String said, String words, int size) {
        List<String> t = Arrays.asList(norm(said).split(" "));
        if (t.size() > 4) return -1;
        String[] places = words.split(";");
        int hit = -1;
        for (int i = 0; i < places.length && i < size; i++) {
            for (String w : places[i].split("\\|")) {
                String n = norm(w);
                // Chinesisch trennt keine Wörter: dort muss die ganze Antwort stimmen.
                if (n.isEmpty() || !t.contains(n)) continue;
                if (hit >= 0 && hit != i) return -1;
                hit = i;
            }
        }
        return hit;
    }

    /** Wie PlaceSearch.norm, behält aber alle Schriften: dort bliebe von «是的» nichts übrig. */
    private static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }
}
