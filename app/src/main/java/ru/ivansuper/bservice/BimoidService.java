package ru.ivansuper.bservice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.SharedPreferences.OnSharedPreferenceChangeListener;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiManager.WifiLock;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.Handler.Callback;
import android.os.IBinder;
import android.os.Message;
import android.os.PowerManager;
import android.os.PowerManager.WakeLock;
import android.os.Vibrator;
import android.preference.PreferenceManager;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.util.Vector;

import ru.ivansuper.bimoidim.BReceiver;
import ru.ivansuper.bimoidim.BufferedDialog;
import ru.ivansuper.bimoidim.ChatActivity;
import ru.ivansuper.bimoidim.ContactListActivity;
import ru.ivansuper.bimoidim.DetailSearchActivity;
import ru.ivansuper.bimoidim.IgnoreActivity;
import ru.ivansuper.bimoidim.Media;
import ru.ivansuper.bimoidim.PreferenceTable;
import ru.ivansuper.bimoidim.ProfilesManager;
import ru.ivansuper.bimoidim.R;
import ru.ivansuper.bimoidim.main;
import ru.ivansuper.bimoidim.proto_utils;
import ru.ivansuper.bimoidim.resources;
import ru.ivansuper.bimoidim.utilities;
import ru.ivansuper.bimoidproto.AccountInfoContainer;
import ru.ivansuper.bimoidproto.Contact;
import ru.ivansuper.bimoidproto.MessagesDump;

public class BimoidService extends Service implements OnSharedPreferenceChangeListener, Callback {
    private WakeLock wake_lock;
    private WifiLock wifi_lock;
    private BReceiver receiver;
    public Handler svcHdl;
    private Vibrator vbr;
    private NotificationManager nm;
    public boolean firstStart = true;
    public ProfilesManager profiles;
    public Handler clHdl;
    public Handler chatHdl;
    public Handler regHdl;
    public Handler searchHdl;
    public Handler ignoreHdl;
    public SharedPreferences prefs;
    public Media media = new Media();
    public boolean reconnect_mode;
    private WakeLock temp_wake_lock;
    private Vector<Contact> opened_contacts = new Vector<Contact>();

    public synchronized boolean itInOpened(Contact contact) {
        return opened_contacts.contains(contact);
    }

    public synchronized void putIntoOpened(Contact contact) {
        if (!opened_contacts.contains(contact)) {
            opened_contacts.addElement(contact);
        }
    }

    public synchronized void removeFromOpened(Contact contact) {
        if (opened_contacts.contains(contact)) {
            opened_contacts.removeElement(contact);
        }
    }

    public Contact getOpened(int idx) {
        Log.i("Service:opened_contacts", "Requested at: " + idx);
        return opened_contacts.get(idx);
    }

    public Contact getOpened(String ID) {
        for (int i = 0; i < opened_contacts.size(); i++) {
            Contact contact = opened_contacts.elementAt(i);
            if (contact.getID().equals(ID)) {
                return contact;
            }
        }
        return null;
    }

    public int getOpenedCount() {
        return opened_contacts.size();
    }

    public synchronized void clearOpened() {
        opened_contacts.clear();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return new binder();
    }

    public class binder extends Binder {
        public BimoidService getService() {
            return BimoidService.this;
        }
    }

    //--------FOREGROUND COMPAT--------
void startForegroundCompat(int id, Notification notification) {
    if (Build.VERSION.SDK_INT >= 34) {
        // Android 14+: specialUse не имеет 6-часового лимита dataSync
        startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        // Android 10–13: лимита ещё нет, оставляем dataSync
        startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
    } else {
        startForeground(id, notification);
    }
}

    void stopForegroundCompat(int id) {
        stopForeground(true);
    }

    private void startForegroundCompat() {
        startForegroundCompat(0xff33, getNotification());
    }

    private int getPendingIntentFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.FLAG_UPDATE_CURRENT;
    }

    private Notification buildModernNotification(Context ctx, int icon, CharSequence ticker, CharSequence title, CharSequence contentText, PendingIntent intent, int flags, boolean withLed, int number) {
        String channelId = "bimoid_main_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(channelId) == null) {
                NotificationChannel channel = new NotificationChannel(
                        channelId,
                        "Bimoid Notifications",
                        NotificationManager.IMPORTANCE_DEFAULT
                );
                manager.createNotificationChannel(channel);
            }
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, channelId)
                .setSmallIcon(icon)
                .setContentTitle(title)
                .setContentText(contentText)
                .setContentIntent(intent)
                .setWhen(System.currentTimeMillis());

        if (ticker != null) {
            builder.setTicker(ticker);
        }
        if (number > 0) {
            builder.setNumber(number);
        }
        if (withLed) {
            builder.setLights(0xff00ff00, 1000, 1000);
        }

        Notification notif = builder.build();
        notif.flags |= flags;
        if (withLed) {
            notif.flags |= Notification.FLAG_SHOW_LIGHTS;
            notif.ledARGB = 0xff00ff00;
            notif.ledOffMS = 1000;
            notif.ledOnMS = 1000;
        }
        return notif;
    }

    private Notification getNotification() {
        CharSequence text = "BimoidIM";
        int icon = R.drawable.icon_not_connected;
        if (profiles != null && profiles.getConnectedProfilesCount() > 0) {
            icon = R.drawable.icon;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, new Intent(this, main.class), getPendingIntentFlags());
        String subText = "";
        if (profiles != null && profiles.list.size() > 1) {
            subText = utilities.match(getString(R.string.s_main_notify), new String[]{
                    String.valueOf(profiles.getConnectedProfilesCount()),
                    String.valueOf(profiles.list.size())
            });
        }
        Context ctx = (resources.ctx != null) ? resources.ctx : this;
        return buildModernNotification(ctx, icon, text, text, subText, contentIntent, Notification.FLAG_ONGOING_EVENT, false, 0);
    }

    //-------End Of Foreground compat-------------
    @Override
    public void onCreate() {
        if (resources.ctx == null) android.os.Process.killProcess(android.os.Process.myPid());
        svcHdl = new Handler(this);
        if (profiles == null) profiles = new ProfilesManager(this);
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        startForegroundCompat();
        vbr = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        initSettings();
        IntentFilter i = new IntentFilter();
        i.addAction("android.intent.action.PHONE_STATE");
        i.addAction("android.media.RINGER_MODE_CHANGED");
        i.addAction("android.net.conn.CONNECTIVITY_CHANGE");
        i.addAction("android.intent.action.SCREEN_OFF");
        i.addAction("android.intent.action.SCREEN_ON");
        receiver = new BReceiver(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, i, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(receiver, i);
        }
        if (prefs.getBoolean("ms_wake_lock", false)) {
            PowerManager pMan = (PowerManager) getSystemService(POWER_SERVICE);
            assert pMan != null;
            wake_lock = pMan.newWakeLock(0x1, "ru.ivansuper.jasmin_wake");
            wake_lock.acquire();
            Log.v("POWER", "WAKE_LOCK ENABLED");
        }
        if (prefs.getBoolean("ms_wifi_lock", true)) {
            WifiManager pMan = (WifiManager) getSystemService(WIFI_SERVICE);
            wifi_lock = pMan.createWifiLock(1, BimoidService.class.getName());
            wifi_lock.acquire();
            Log.v("POWER", "WIFI_LOCK ENABLED");
        }
    }

@Override
public void onDestroy() {
    prefs.unregisterOnSharedPreferenceChangeListener(this);
    if (receiver != null) {
        try {
            unregisterReceiver(receiver);
        } catch (Exception e) {
            // ресивер уже не зарегистрирован — игнорируем
        }
        receiver = null;
    }
    performDestroying();
    super.onDestroy();
}

public void performDestroying() {
    if (wake_lock != null) {
        if (wake_lock.isHeld()) wake_lock.release();
        wake_lock = null;
    }
    if (wifi_lock != null) {
        if (wifi_lock.isHeld()) wifi_lock.release();
        wifi_lock = null;
    }
    if (temp_wake_lock != null) {
        if (temp_wake_lock.isHeld()) temp_wake_lock.release();
        temp_wake_lock = null;
    }
}

    private void initSettings() {
        PreferenceTable.show_groups = prefs.getBoolean("ms_groups", true);
        PreferenceTable.show_offline = prefs.getBoolean("ms_offline", true);
        Media.silent_mode = !prefs.getBoolean("ms_sounds", true);
        PreferenceTable.personal_notify = prefs.getBoolean("ms_personal_notify", false);
        PreferenceTable.addit_desc_under_nick = prefs.getBoolean("ms_show_addit_desc", false);
        PreferenceTable.vibro = prefs.getBoolean("ms_vibro", true);
        PreferenceTable.store_history = prefs.getBoolean("ms_store_history", true);
PreferenceTable.hide_empty_groups = prefs.getBoolean("ms_hide_empty_groups", false);
}

@Override
public void onSharedPreferenceChanged(SharedPreferences sharedPreferences,
String key) {
initSettings();
handleContactListNeedRebuild();
}
public void handleScreenTurnedOff() {
}
public void handleScreenTurnedOn() {
}
public void updateStatusBarIcon() {
nm.notify(0xff33, getNotification());
}
public void checkUnreaded() {
if (PreferenceTable.personal_notify) return;
MessagesDump dump = new MessagesDump();
profiles.getUnreadedDump(dump);
if (dump.messages > 0) {
nm.notify(0xffff, getUnreadedNotification(dump));
} else {
nm.cancel(0xffff);
}
}
public synchronized void putMessageNotify(final Contact contact, final String nick, final String text) {
runOnUi(new Runnable() {
@Override
public void run() {
MNotification mn = new MNotification();
Intent intent = new Intent(BimoidService.this, main.class);
final String schema = proto_utils.getSchema(contact);
intent.setAction(schema);
mn.intent = intent;
mn.nick = nick;
mn.text = text;
mn.schema = schema;
NotifyManager.put(mn);
checkUnreaded();
}
});
}
public synchronized void removeMessageNotify(Contact contact) {
NotifyManager.remove(proto_utils.getSchema(contact));
checkUnreaded();
}
private Notification getUnreadedNotification(MessagesDump dump) {
CharSequence text = getString(R.string.s_has_unreaded_messages);
Intent i = new Intent(this, main.class);
i.setAction("OPEN_CHAT");
PendingIntent contentIntent = PendingIntent.getActivity(this, 0, i, getPendingIntentFlags());
String subText = utilities.match(getString(R.string.s_x_messages_from_y_contacts), new String[]{
String.valueOf(dump.messages),
String.valueOf(dump.contacts)
});
return buildModernNotification(this, R.drawable.inc_msg_animated, text, text, subText, contentIntent, Notification.FLAG_AUTO_CANCEL, true, 0);
}
public void createAuthNotify(int id, int icon, String header, String text) {
PendingIntent contentIntent = PendingIntent.getActivity(this, 0, new Intent(this, main.class), getPendingIntentFlags());
Notification notification = buildModernNotification(this, icon, null, header, text, contentIntent, Notification.FLAG_AUTO_CANCEL, true, 0);
nm.notify(id, notification);
}
public void cancelAuthNotify(int id) {
nm.cancel(id);
}
public void createPersonalMessageNotify(int id, int icon, String header, String text, Contact contact, int custom_index) {
if (!PreferenceTable.personal_notify) return;
Intent intent = new Intent(this, main.class);
intent.setAction("%MSG%" + contact.getID() + ";;;" + contact.getProfile().ID + ";;;" + String.valueOf(contact.getTransportId()));
PendingIntent contentIntent = PendingIntent.getActivity(this, id, intent, getPendingIntentFlags());
int count = (custom_index == -1) ? contact.getUnreadCount() : custom_index;
Notification notification = buildModernNotification(this, icon, null, header, text, contentIntent, Notification.FLAG_AUTO_CANCEL, true, count);
Log.i("NOTIFY_ID", String.valueOf(id));
nm.notify(id, notification);
}
public void createPersonalFileNotify(int id, int icon, String header, String text, Contact contact, int custom_index) {
Intent intent = new Intent(this, main.class);
intent.setAction("%MSG%" + contact.getID() + ";;;" + contact.getProfile().ID + ";;;" + String.valueOf(contact.getTransportId()));
PendingIntent contentIntent = PendingIntent.getActivity(this, id, intent, getPendingIntentFlags());
int count = (custom_index == -1) ? contact.getUnreadCount() : custom_index;
Notification notification = buildModernNotification(this, icon, null, header, text, contentIntent, Notification.FLAG_AUTO_CANCEL, true, count);
Log.i("NOTIFY_ID", String.valueOf(id));
nm.notify(id, notification);
}
public void cancelPersonalMessageNotify(int id) {
Log.i("NOTIFY_ID(CANCEL)", String.valueOf(id));
nm.cancel(id);
}
public void showDialogInSearch(String header, String text) {
if (searchHdl != null) {
Message msg = Message.obtain(searchHdl,
DetailSearchActivity.HANDLE_NOTIFICATION, new BufferedDialog(3, header, text));
searchHdl.sendMessage(msg);
}
}
public void handleSearchResult(AccountInfoContainer result) {
if (searchHdl != null) {
Message msg = Message.obtain(searchHdl,
DetailSearchActivity.HANDLE_SEARCH_RESULT, result);
searchHdl.sendMessage(msg);
}
}
public void handleSearchEnd() {
if (searchHdl != null)
searchHdl.sendEmptyMessage(DetailSearchActivity.HANDLE_SEARCH_END);
}
public void showProgressInContactList(String text) {
if (clHdl != null) {
Message msg = Message.obtain(clHdl,
ContactListActivity.SHOW_PROGRESS_DIALOG, text);
clHdl.sendMessage(msg);
}
}
public void hideProgressInContactList() {
if (clHdl != null) {
Message msg = Message.obtain(clHdl,
ContactListActivity.HIDE_PROGRESS_DIALOG);
clHdl.sendMessage(msg);
}
}
public void showErrorDialogInContactList(String header, String text, String error) {
if (clHdl != null) {
Message msg = Message.obtain(clHdl,
ContactListActivity.SHOW_ERROR_DIALOG, new BufferedDialog(3, header, text, error));
clHdl.sendMessage(msg);
}
}
public void showDialogInContactList(String header, String text) {
if (clHdl != null) {
Message msg = Message.obtain(clHdl,
ContactListActivity.SHOW_INFO_DIALOG, new BufferedDialog(3, header, text));
clHdl.sendMessage(msg);
}
}
public void showAccountInfoDialogInContactList(AccountInfoContainer info) {
if (clHdl != null) {
Message msg = Message.obtain(clHdl,
ContactListActivity.SHOW_ACCOUNT_INFO_DIALOG, info);
clHdl.sendMessage(msg);
}
}
public void refreshRegistrationState() {
if (regHdl != null)
regHdl.sendEmptyMessage(ContactListActivity.REBUILD_LIST);
}
public void handleContactlistReturnToContacts() {
if (clHdl != null)
clHdl.sendEmptyMessage(ContactListActivity.RETURN_TO_CONTACTS);
}
public void handleIgnoreListNeedRebuild() {
if (ignoreHdl != null)
ignoreHdl.sendEmptyMessage(IgnoreActivity.UPDATE_LIST);
}
public void handleContactListNeedRebuild() {
if (clHdl != null)
clHdl.sendEmptyMessage(ContactListActivity.REBUILD_LIST);
}
public void handleContactListNeedRefresh() {
if (clHdl != null)
clHdl.sendEmptyMessage(ContactListActivity.REFRESH_LIST);
}
public void handleProfileStatusChanged() {
updateStatusBarIcon();
if (clHdl != null)
clHdl.sendEmptyMessage(ContactListActivity.BUILD_BOTTOM_PANEL);
}
public void refreshContactListInterface() {
if (clHdl != null)
clHdl.sendEmptyMessage(ContactListActivity.REINIT_INTERFACE);
}
public void refreshChatUserInfo() {
if (chatHdl != null)
chatHdl.sendEmptyMessage(ChatActivity.UPDATE_USER_INFO);
}
public void rebuildChat() {
if (chatHdl != null)
chatHdl.sendEmptyMessage(ChatActivity.REBUILD_CHAT);
}
public void refreshChat() {
if (chatHdl != null)
chatHdl.sendEmptyMessage(ChatActivity.REFRESH_CHAT);
}
public void doVibrate(long how_long) {
if (vbr != null)
if (PreferenceTable.vibro)
vbr.vibrate(how_long);
}
@Override
public boolean handleMessage(Message arg0) {
return false;
}
public Vector profiles_in_reconnection = new Vector();
private void updateWake() {
if (wake_lock != null) return;
if (profiles_in_reconnection.size() > 0) {
if (temp_wake_lock != null)
if (temp_wake_lock.isHeld()) return;
PowerManager pMan = (PowerManager) getSystemService(POWER_SERVICE);
temp_wake_lock = pMan.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "ru.ivansuper.bimoid_reconnect_wake");
temp_wake_lock.acquire();
} else {
if (temp_wake_lock != null) {
if (temp_wake_lock.isHeld())
temp_wake_lock.release();
}
}
}
public synchronized void addWakeLock(String tag) {
if (!profiles_in_reconnection.contains(tag)) {
profiles_in_reconnection.addElement(tag);
updateWake();
}
}
public synchronized void removeWakeLock(String tag) {
if (profiles_in_reconnection.contains(tag)) {
profiles_in_reconnection.removeElement(tag);
updateWake();
}
}
public void showToast(final String text, final int length) {
this.svcHdl.post(new Runnable() {
@Override
public void run() {
Toast.makeText(BimoidService.this, text, length).show();
}
});
}
public final void runOnUi(Runnable task) {
svcHdl.post(task);
}
public final void runOnUi(Runnable task, long delay) {
svcHdl.postDelayed(task, delay);
}
}