package com.agrism.gateway;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;

/**
 * Tab order: if {@code serverSynced} — Conversations, Dashboard, Settings.
 * Otherwise — Settings, Dashboard, Conversations (setup-first).
 */
public class MainPagerAdapter extends FragmentStateAdapter {

    private static final int KIND_CONVERSATIONS = 0;
    private static final int KIND_DASHBOARD = 1;
    private static final int KIND_SETTINGS = 2;

    private final int[] order = new int[3];
    /** Distinguishes tab layouts so ViewPager2 does not reuse the wrong Fragment after order changes. */
    private final long layoutStamp;

    public MainPagerAdapter(@NonNull FragmentActivity fa, boolean serverSynced) {
        super(fa);
        layoutStamp = serverSynced ? 1L : 0L;
        if (serverSynced) {
            order[0] = KIND_CONVERSATIONS;
            order[1] = KIND_DASHBOARD;
            order[2] = KIND_SETTINGS;
        } else {
            order[0] = KIND_SETTINGS;
            order[1] = KIND_DASHBOARD;
            order[2] = KIND_CONVERSATIONS;
        }
    }

    @Override
    public long getItemId(int position) {
        return (layoutStamp * 100L) + (order[position] * 10L) + position;
    }

    @Override
    public boolean containsItem(long itemId) {
        for (int i = 0; i < getItemCount(); i++) {
            if (getItemId(i) == itemId) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        switch (order[position]) {
            case KIND_CONVERSATIONS:
                return new ConversationsFragment();
            case KIND_SETTINGS:
                return new SettingsFragment();
            default:
                return new DashboardFragment();
        }
    }

    @Override
    public int getItemCount() {
        return 3;
    }

    public int getTabTitleRes(int position) {
        switch (order[position]) {
            case KIND_CONVERSATIONS:
                return R.string.tab_conversations;
            case KIND_SETTINGS:
                return R.string.tab_settings;
            default:
                return R.string.tab_dashboard;
        }
    }
}
