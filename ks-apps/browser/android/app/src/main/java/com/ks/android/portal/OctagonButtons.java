package com.ks.android.portal;

final class OctagonButtons {
    private OctagonButtons() {
    }

    static void apply(OctagonIconView button, CharSequence label, int iconRes) {
        apply(button, label, iconRes, false);
    }

    static void apply(OctagonIconView button, CharSequence label, int iconRes,
                      boolean destructive) {
        if (button == null) {
            return;
        }
        button.setCornerScale(0.5f);
        button.setLongHorizontalSides(true);
        button.setFillWidth(true);
        button.setLabel(label);
        button.setImageResource(iconRes);
        button.setContentDescription(label);
        button.setDestructive(destructive);
    }
}
