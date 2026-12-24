package com.headqlink.link;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import com.andrerinas.openheadunit.R;

import java.util.ArrayList;

/** Eine gesprochene Eingabe über die Spracherkennung des Handys. Was gesagt wurde, steht nie im Protokoll. */
final class VoiceInput {
    interface Listener {
        /** Zwischenstand: hört zu, oder was bisher verstanden wurde. */
        void onStatus(String text);

        void onText(String text);

        /** Beendet ohne Text; message erklärt, warum. */
        void onFailed(String message);
    }

    private SpeechRecognizer speech;

    boolean listening() {
        return speech != null;
    }

    void start(Context c, Listener l) {
        stop();
        if (c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            l.onFailed(Str.get(R.string.hql_search_voice_permission));
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(c)) {
            l.onFailed(Str.get(R.string.hql_search_voice_none));
            return;
        }
        speech = SpeechRecognizer.createSpeechRecognizer(c);
        speech.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {
                l.onStatus(Str.get(R.string.hql_search_listening));
            }

            @Override
            public void onPartialResults(Bundle b) {
                String t = first(b);
                if (!t.isEmpty()) l.onStatus(t);
            }

            @Override
            public void onResults(Bundle b) {
                String t = first(b);
                stop();
                if (t.isEmpty()) l.onFailed(Str.get(R.string.hql_search_voice_nothing));
                else l.onText(t);
            }

            @Override
            public void onError(int error) {
                stop();
                L.i("Spracheingabe: nichts verstanden (Fehler " + error + ")");
                l.onFailed(Str.get(error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        ? R.string.hql_search_voice_permission : R.string.hql_search_voice_nothing));
            }

            @Override
            public void onEndOfSpeech() {
                l.onStatus(Str.get(R.string.hql_searching));
            }

            @Override
            public void onBeginningOfSpeech() {
            }

            @Override
            public void onRmsChanged(float rmsdB) {
            }

            @Override
            public void onBufferReceived(byte[] buffer) {
            }

            @Override
            public void onEvent(int eventType, Bundle params) {
            }
        });
        Intent in = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        in.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        in.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Str.locale().toLanguageTag());
        in.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        in.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try {
            speech.startListening(in);
        } catch (RuntimeException e) {
            stop();
            l.onFailed(Str.get(R.string.hql_search_voice_none));
        }
    }

    void stop() {
        if (speech == null) return;
        try {
            speech.cancel();
            speech.destroy();
        } catch (RuntimeException ignored) {
            // Schon beendet.
        }
        speech = null;
    }

    private static String first(Bundle b) {
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() || r.get(0) == null ? "" : r.get(0).trim();
    }
}
