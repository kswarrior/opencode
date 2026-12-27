package com.ks.android.portal;

import android.app.Activity;

import java.util.ArrayList;
import java.util.List;

final class GroupPickerDialog {
    interface Listener {
        void onGroupSelected(TabGroup group);

        void onNewGroup();

        void onRemoveFromGroup();
    }

    private GroupPickerDialog() {
    }

    static void show(final Activity activity, TabManager tabManager, int currentGroupId,
                     final Listener listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || tabManager == null) {
            return;
        }
        final List<TabGroup> groups = new ArrayList<TabGroup>(tabManager.getGroups());
        List<KsDialog.MenuAction> actionList = new ArrayList<KsDialog.MenuAction>();
        for (int i = 0; i < groups.size(); i++) {
            TabGroup group = groups.get(i);
            int count = tabManager.countTabsInGroup(group.id);
            CharSequence label = group.name + " "
                    + activity.getString(R.string.tabs_group_count, count);
            KsDialog.MenuAction action = new KsDialog.MenuAction(label,
                    GroupStyle.iconRes(group.icon), true).rowHeight(35).fillWidth()
                    .checked(group.id == currentGroupId);
            if (GroupStyle.isCustomIcon(group.icon)) {
                action.iconDrawable(GroupStyle.iconDrawable(activity, group.icon,
                        group.color));
            }
            actionList.add(action);
        }
        final int newGroupPosition = actionList.size();
        actionList.add(new KsDialog.MenuAction(R.string.tabs_new_group,
                R.drawable.ic_add, true).rowHeight(35).fillWidth());
        int removePosition = -1;
        if (currentGroupId != 0) {
            removePosition = actionList.size();
            actionList.add(new KsDialog.MenuAction(R.string.tabs_remove_from_group,
                    R.drawable.ic_close, true).rowHeight(35).fillWidth());
        }
        final int removeIndex = removePosition;
        final KsDialog.MenuAction[] actions = actionList.toArray(
                new KsDialog.MenuAction[actionList.size()]);
        final int[] ids = new int[actions.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i;
        }
        KsDialog.menu(activity, R.string.tabs_move_to_group, ids, actions,
                new KsDialog.ChoiceAction() {
                    @Override
                    public void run(int index) {
                        if (index < groups.size()) {
                            if (listener != null) {
                                listener.onGroupSelected(groups.get(index));
                            }
                        } else if (index == newGroupPosition) {
                            if (listener != null) {
                                listener.onNewGroup();
                            }
                        } else if (index == removeIndex) {
                            if (listener != null) {
                                listener.onRemoveFromGroup();
                            }
                        }
                    }
                });
    }
}
