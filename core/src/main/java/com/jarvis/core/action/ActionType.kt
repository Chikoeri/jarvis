package com.jarvis.core.action

/**
 * The executor's dispatch keys for every action of spec 9.3. The action vocabulary itself is defined
 * once, in core/src/main/assets/action_schema.json; [ActionValidator] maps a validated wire name to
 * one of these entries and fails loudly if the schema and this list ever disagree.
 *
 * passive = true marks the actions of spec 6.2.2 that skip the post-action verification observation.
 */
enum class ActionType(val wireName: String, val passive: Boolean) {
    OPEN_APP("open_app", passive = false),
    OPEN_URL("open_url", passive = false),
    OPEN_PROFILE("open_profile", passive = false),
    LIST_APPS("list_apps", passive = true),
    BACK("back", passive = false),
    HOME("home", passive = false),
    RECENTS("recents", passive = false),
    CLOSE_ALL_APPS("close_all_apps", passive = false),
    OPEN_NOTIFICATIONS("open_notifications", passive = false),
    OPEN_QUICK_SETTINGS("open_quick_settings", passive = false),
    READ_SCREEN("read_screen", passive = true),
    SCREENSHOT("screenshot", passive = true),
    TAP_TEXT("tap_text", passive = false),
    TAP_XY("tap_xy", passive = false),
    LONG_PRESS_TEXT("long_press_text", passive = false),
    LONG_PRESS_XY("long_press_xy", passive = false),
    SCROLL("scroll", passive = false),
    SWIPE("swipe", passive = false),
    TYPE_TEXT("type_text", passive = false),
    PRESS_KEY("press_key", passive = false),
    SUBMIT("submit", passive = false),
    CLEAR_TEXT("clear_text", passive = false),
    WAIT("wait", passive = true),
    GET_DEVICE_STATE("get_device_state", passive = true),
    GET_BATTERY("get_battery", passive = true),
    SET_SETTING("set_setting", passive = false),
    SET_RINGTONE("set_ringtone", passive = false),
    TOGGLE("toggle", passive = false),
    SET_ALARM("set_alarm", passive = false),
    SET_TIMER("set_timer", passive = false),
    ADD_CALENDAR_EVENT("add_calendar_event", passive = false),
    COPY_TO_CLIPBOARD("copy_to_clipboard", passive = true),
    SHARE_TEXT("share_text", passive = false),
    OPEN_SETTINGS_PAGE("open_settings_page", passive = false),
    CALL("call", passive = false),
    SEND_SMS("send_sms", passive = false),
    SEND_WHATSAPP("send_whatsapp", passive = false),
    WHATSAPP_CALL("whatsapp_call", passive = false),
    SEND_EMAIL("send_email", passive = false),
    OPEN_CONTACT("open_contact", passive = false),
    MEDIA_CONTROL("media_control", passive = false),
    RECORD_AUDIO("record_audio", passive = false),
    DOWNLOAD_FILE("download_file", passive = false),
    DOWNLOAD_AUDIO("download_audio", passive = false),
    INSTALL_APK("install_apk", passive = false),
    LIST_FILES("list_files", passive = true),
    MOVE_FILE("move_file", passive = false),
    COPY_FILE("copy_file", passive = false),
    RENAME_FILE("rename_file", passive = false),
    DELETE_FILE("delete_file", passive = false),
    CREATE_FOLDER("create_folder", passive = false),
    INSTAGRAM_POST("instagram_post", passive = false),
    INSTAGRAM_DM("instagram_dm", passive = false),
    X_SEARCH("x_search", passive = false),
    X_POST("x_post", passive = false),
    ASK_USER("ask_user", passive = true),
    PAUSE_FOR_USER("pause_for_user", passive = true),
    SPEAK("speak", passive = true),
    NOTIFY("notify", passive = true),
    FINISH("finish", passive = true),
    SHELL_ROOT("shell_root", passive = false),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wireName }
        fun fromWire(name: String): ActionType? = byWire[name]
    }
}
