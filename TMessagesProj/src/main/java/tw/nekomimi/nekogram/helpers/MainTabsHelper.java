package tw.nekomimi.nekogram.helpers;

import xyz.nextalone.nagram.NaConfig;

public final class MainTabsHelper {
    public static final int MAIN_TABS_HEIGHT = 56;
    public static final int MAIN_TABS_MARGIN = 8;
    public static final int MAIN_TABS_MARGIN_COMPACT = 4;
    public static final int FILTER_TABS_HEIGHT = 36;
    public static final int TAB_WIDTH = 80;
    public static final int TAB_PADDING = 4;

    private MainTabsHelper() {
    }

    public static boolean isMainTabsHideTitleStyle() {
        return NaConfig.INSTANCE.getMainTabsHideTitles().Bool();
    }

    public static int getMainTabsHeight() {
        return isMainTabsHideTitleStyle() ? FILTER_TABS_HEIGHT : MAIN_TABS_HEIGHT;
    }

    public static int getMainTabsMargin() {
        return isMainTabsHideTitleStyle() ? MAIN_TABS_MARGIN_COMPACT : MAIN_TABS_MARGIN;
    }

    public static int getMainTabsHeightWithMargins() {
        return getMainTabsHeight() + getMainTabsMargin() * 2;
    }

    public static boolean isContactsTabHidden() {
        return NaConfig.INSTANCE.getMainTabsHideContacts().Bool();
    }

    public static int getChatsPosition() {
        return 0;
    }

    public static int getContactsPosition() {
        return 1;
    }

    public static boolean isCommonPostsTabHidden() {
        return !NaConfig.INSTANCE.getShowCommonPostsTab().Bool();
    }

    public static int getCommonPostsPosition() {
        return isContactsTabHidden() ? 1 : 2;
    }

    // Derived rather than hardcoded: every tab after an optional one shifts with it.
    public static int getCallsOrSettingsPosition() {
        return getCommonPostsPosition() + (isCommonPostsTabHidden() ? 0 : 1);
    }

    public static int getProfilePosition() {
        return getCallsOrSettingsPosition() + 1;
    }

    public static int getFragmentsCount() {
        return getProfilePosition() + 1;
    }

    public static int getTabsViewWidth() {
        return TAB_WIDTH * getFragmentsCount() + (getMainTabsMargin() + TAB_PADDING) * 2;
    }
}
