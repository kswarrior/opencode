package com.ks.android.portal;

import android.app.Activity;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

final class CookieDialog {
    private CookieDialog() {
    }

    static void show(final Activity activity, final String url) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final String host = SiteSettingsStore.hostOf(url);
        final List<SiteCookies.Cookie> cookies = SiteCookies.cookies(url);
        List<KsDialog.MenuAction> actionList = new ArrayList<KsDialog.MenuAction>();
        for (int i = 0; i < cookies.size(); i++) {
            final SiteCookies.Cookie cookie = cookies.get(i);
            String value = TextUtils.isEmpty(cookie.value)
                    ? activity.getString(R.string.site_cookie_empty_value) : cookie.value;
            CharSequence label = activity.getString(R.string.label_with_value,
                    cookie.name, value);
            actionList.add(new KsDialog.MenuAction(label, R.drawable.ic_cookie, true)
                    .rowColumns(1).removable(new Runnable() {
                        @Override
                        public void run() {
                            SiteCookies.delete(url, cookie.name);
                            KsToast.show(activity, R.string.site_cookies_deleted);
                            show(activity, url);
                        }
                    }));
        }
        if (cookies.isEmpty()) {
            actionList.add(new KsDialog.MenuAction(R.string.site_cookies_empty,
                    R.drawable.ic_cookie, false).rowColumns(1));
        }
        final int deleteAllPosition = actionList.size();
        actionList.add(new KsDialog.MenuAction(R.string.site_cookies_delete_all,
                R.drawable.ic_delete, !cookies.isEmpty()).rowColumns(2).destructive());

        final KsDialog.MenuAction[] actions = actionList.toArray(
                new KsDialog.MenuAction[actionList.size()]);
        final int[] ids = new int[actions.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i;
        }
        KsDialog.menu(activity, R.string.site_cookies_title, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index == deleteAllPosition) {
                            confirmDeleteAll(activity, url, host);
                        }
                    }
                }, false, null, null);
    }

    private static void confirmDeleteAll(final Activity activity, final String url,
                                         String host) {
        String site = TextUtils.isEmpty(host) ? url : host;
        KsDialog.confirmDanger(activity, R.string.site_cookies_delete_all_title,
                activity.getString(R.string.site_cookies_delete_all_message, site),
                R.string.dialog_cancel, R.string.site_cookies_delete_confirm,
                new KsDialog.Action() {
                    @Override
                    public void run() {
                        SiteCookies.deleteAll(url);
                        KsToast.show(activity, R.string.site_cookies_deleted);
                        show(activity, url);
                    }
                });
    }
}
