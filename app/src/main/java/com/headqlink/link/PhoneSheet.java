package com.headqlink.link;

import android.view.View;

import com.andrerinas.openheadunit.R;

/** «Telefon»: Platz für die eigene Anrufverwaltung (eigene Phase). Bis dahin sagt er, wo Anrufe heute laufen. */
final class PhoneSheet implements CarScreen {
    @Override
    public View create(Host h) {
        android.widget.TextView t = CarStyle.text(h.context(), Str.get(R.string.hql_col_phone_note), 30, CarTheme.colors().text);
        t.setPadding(40, 24, 40, 24);
        t.setLineSpacing(0, 1.2f);
        return t;
    }
}
