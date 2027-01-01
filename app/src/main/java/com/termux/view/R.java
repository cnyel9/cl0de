package com.termux.view;

/**
 * The vendored terminal-view code (see NOTICE.md) reads its resources through com.termux.view.R,
 * which its own library module used to generate. This app generates one R under its own namespace,
 * so this stub forwards the three ids the vendored code uses; the resources themselves are copied
 * into the app's res/ unchanged. This file is Cl0de's, not part of the vendored code.
 */
public final class R {
    private R() {}

    public static final class drawable {
        public static final int text_select_handle_left_material = com.cl0de.app.R.drawable.text_select_handle_left_material;
        public static final int text_select_handle_right_material = com.cl0de.app.R.drawable.text_select_handle_right_material;
    }

    public static final class string {
        public static final int copy_text = com.cl0de.app.R.string.copy_text;
        public static final int paste_text = com.cl0de.app.R.string.paste_text;
        public static final int text_selection_more = com.cl0de.app.R.string.text_selection_more;
    }
}
