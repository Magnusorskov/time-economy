import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.Attention;
import Toybox.WatchUi;

// Main screen: balance, the running session and its timer. Tap for actions; START pauses and
// resumes a running activity (or opens the actions when nothing runs).
class MainView extends WatchUi.View {
    var timer as Timer.Timer?;

    function initialize() {
        View.initialize();
    }

    function onShow() as Void {
        timer = new Timer.Timer();
        timer.start(method(:tick), 1000, true);
        PhoneLink.flush();
    }

    function onHide() as Void {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    function tick() as Void {
        WatchUi.requestUpdate();
    }

    // Mint theme accents, matching the phone and Mac (dark variants).
    const EARN = 0x3DDC97;
    const EARN_SOFT = 0x15302A;
    const SPEND = 0xFFB454;
    const NIGHT = 0xA5A2FF;
    const MUTED = 0x9DA6B0;

    function onUpdate(dc as Graphics.Dc) as Void {
        var w = dc.getWidth();
        var h = dc.getHeight();
        var center = Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER;
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_BLACK);
        dc.clear();

        // Soft tinted header holding the points, like the phone's hero.
        dc.setColor(EARN_SOFT, Graphics.COLOR_TRANSPARENT);
        dc.fillRectangle(0, 0, w, h * 0.48);

        var snap = Snapshot.get();
        var bed = snap == null ? null : snap["bed"];
        dc.setColor(bed != null ? NIGHT : EARN, Graphics.COLOR_TRANSPARENT);
        dc.drawText(w / 2, h * 0.17, Graphics.FONT_XTINY, bed != null ? "BEDTIME" : "POINTS", center);
        dc.setColor(EARN, Graphics.COLOR_TRANSPARENT);
        dc.drawText(w / 2, h * 0.33, Graphics.FONT_NUMBER_MEDIUM, Snapshot.points().format("%d"), center);

        var act = Snapshot.active();
        if (act != null) {
            var reward = "REWARD".equals(act["kind"] as Object?);
            var tint = reward ? SPEND : EARN;
            dc.setColor(tint, Graphics.COLOR_TRANSPARENT);
            dc.fillCircle(w * 0.22, h * 0.57, 5);
            var paused = Snapshot.isPaused(act);
            dc.drawText(w / 2, h * 0.57, Graphics.FONT_XTINY, (act["name"] as String) + (paused ? " · paused" : ""), center);
            var t = act["stop"] != null
                ? Snapshot.clock((act["stop"] as Number) - Snapshot.now()) + " left"
                : Snapshot.clock(Snapshot.elapsed(act));
            dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
            dc.drawText(w / 2, h * 0.68, Graphics.FONT_MEDIUM, t, center);
        } else {
            dc.setColor(MUTED, Graphics.COLOR_TRANSPARENT);
            dc.drawText(w / 2, h * 0.58, Graphics.FONT_XTINY, "Nothing running", center);
            var lock = Snapshot.lock();
            if (lock != null) {
                dc.setColor(SPEND, Graphics.COLOR_TRANSPARENT);
                dc.drawText(w / 2, h * 0.69, Graphics.FONT_XTINY, "Unlock: " + lock, center);
            }
        }
        dc.setColor(Graphics.COLOR_DK_GRAY, Graphics.COLOR_TRANSPARENT);
        dc.drawText(w / 2, h * 0.84, Graphics.FONT_XTINY, PhoneLink.outbox().size() > 0 ? "Syncing…" : "", center);
    }
}

class MainDelegate extends WatchUi.BehaviorDelegate {
    function initialize(view as MainView) {
        BehaviorDelegate.initialize();
    }

    // The top-right (start/stop) button pauses and resumes a running activity, like Garmin's
    // own activity apps. Otherwise, and on a tap, it opens the menu (Stop is there).
    function onSelect() as Boolean {
        var act = Snapshot.active();
        if (act != null && "ACTIVITY".equals(act["kind"] as Object?)) {
            if (Snapshot.isPaused(act)) {
                PhoneLink.resumeSession();
            } else {
                PhoneLink.pauseSession();
            }
            if (Attention has :vibrate) {
                Attention.vibrate([new Attention.VibeProfile(50, 120)]);
            }
            WatchUi.requestUpdate();
            return true;
        }
        Menus.openActions();
        return true;
    }

    function onTap(evt as WatchUi.ClickEvent) as Boolean {
        Menus.openActions();
        return true;
    }
}

// Two presses for anything: actions -> pick an activity or reward.
module Menus {
    function openActions() as Void {
        var menu = new WatchUi.Menu2({:title => "Time Economy"});
        var act = Snapshot.active();
        if (act != null) {
            if ("ACTIVITY".equals(act["kind"] as Object?)) {
                var paused = Snapshot.isPaused(act);
                menu.addItem(new WatchUi.MenuItem(paused ? "Resume" : "Pause", null, paused ? :resume : :pause, {}));
            }
            menu.addItem(new WatchUi.MenuItem("Stop", Snapshot.activeLine(), :stop, {}));
        }
        menu.addItem(new WatchUi.MenuItem("Earn", null, :earn, {}));
        menu.addItem(new WatchUi.MenuItem("Spend", null, :spend, {}));
        WatchUi.pushView(menu, new ActionsDelegate(), WatchUi.SLIDE_UP);
    }

    function openList(kind as String) as Void {
        var snap = Snapshot.get();
        var reward = kind.equals("REWARD");
        var items = snap == null ? null : snap[reward ? "rews" : "acts"] as Array?;
        var menu = new WatchUi.Menu2({:title => reward ? "Spend" : "Earn"});
        if (items == null || items.size() == 0) {
            menu.addItem(new WatchUi.MenuItem("Open phone app", null, :none, {}));
        } else {
            for (var i = 0; i < items.size(); i++) {
                var row = items[i] as Array;
                // Rewards: [id, name, seconds bought and left, minutes that can be bought now].
                var sub = null;
                if (reward) {
                    var buyable = row.size() > 3 ? row[3] as Number : 0;
                    sub = Snapshot.minutes(row[2] as Number) + " left" + (buyable > 0 ? " · buy " + (buyable < 15 ? buyable : 15) + "m" : "");
                }
                menu.addItem(new WatchUi.MenuItem(row[1] as String, sub, row, {}));
            }
        }
        WatchUi.pushView(menu, new ListDelegate(kind), WatchUi.SLIDE_LEFT);
    }
}

class ActionsDelegate extends WatchUi.Menu2InputDelegate {
    function initialize() {
        Menu2InputDelegate.initialize();
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var id = item.getId();
        if (id == :stop) {
            PhoneLink.stopSession();
            WatchUi.popView(WatchUi.SLIDE_DOWN);
        } else if (id == :pause) {
            PhoneLink.pauseSession();
            WatchUi.popView(WatchUi.SLIDE_DOWN);
        } else if (id == :resume) {
            PhoneLink.resumeSession();
            WatchUi.popView(WatchUi.SLIDE_DOWN);
        } else if (id == :earn) {
            Menus.openList("ACTIVITY");
        } else if (id == :spend) {
            Menus.openList("REWARD");
        }
    }
}

class ListDelegate extends WatchUi.Menu2InputDelegate {
    var kind as String;

    function initialize(kind as String) {
        Menu2InputDelegate.initialize();
        self.kind = kind;
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var row = item.getId();
        if (row instanceof Array) {
            var r = row as Array;
            if (kind.equals("REWARD")) {
                var buyable = r.size() > 3 ? r[3] as Number : 0;
                if (buyable <= 0) {
                    return; // nothing can be bought now; the phone would refuse it anyway
                }
                PhoneLink.buy(r[0] as String, buyable < 15 ? buyable : 15);
            } else {
                PhoneLink.startSession(kind, r[0] as String, r[1] as String);
            }
            WatchUi.popView(WatchUi.SLIDE_RIGHT);
            WatchUi.popView(WatchUi.SLIDE_DOWN);
        }
    }
}

// Glance: balance and the running session, readable without opening the app.
(:glance)
class TimeGlance extends WatchUi.GlanceView {
    function initialize() {
        GlanceView.initialize();
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
        var line = Snapshot.activeLine();
        var text = "Time Economy\n" + Snapshot.points().format("%d") + " pts" + (line != null ? " · " + line : "");
        dc.drawText(0, dc.getHeight() / 2, Graphics.FONT_XTINY, text, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
    }
}
