import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.WatchUi;

// Main screen: balance, the running session and its timer. Tap (or press START) for actions.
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

    function onUpdate(dc as Graphics.Dc) as Void {
        var w = dc.getWidth();
        var h = dc.getHeight();
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_BLACK);
        dc.clear();

        var snap = Snapshot.get();
        var bed = snap == null ? null : snap["bed"];
        dc.drawText(w / 2, h * 0.22, Graphics.FONT_XTINY, bed != null ? "Bedtime" : "Points", Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
        dc.drawText(w / 2, h * 0.36, Graphics.FONT_NUMBER_MEDIUM, Snapshot.points().format("%d"), Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);

        var act = Snapshot.active();
        if (act != null) {
            var reward = "REWARD".equals(act["kind"] as Object?);
            dc.setColor(reward ? Graphics.COLOR_ORANGE : Graphics.COLOR_GREEN, Graphics.COLOR_TRANSPARENT);
            dc.drawText(w / 2, h * 0.56, Graphics.FONT_SMALL, act["name"] as String, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
            var t = act["stop"] != null
                ? Snapshot.clock((act["stop"] as Number) - Snapshot.now()) + " left"
                : Snapshot.clock(Snapshot.now() - (act["start"] as Number));
            dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
            dc.drawText(w / 2, h * 0.68, Graphics.FONT_MEDIUM, t, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
        } else {
            dc.setColor(Graphics.COLOR_LT_GRAY, Graphics.COLOR_TRANSPARENT);
            dc.drawText(w / 2, h * 0.6, Graphics.FONT_SMALL, "Nothing running", Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
            var lock = Snapshot.lock();
            if (lock != null) {
                dc.setColor(Graphics.COLOR_ORANGE, Graphics.COLOR_TRANSPARENT);
                dc.drawText(w / 2, h * 0.71, Graphics.FONT_XTINY, "Unlock: " + lock, Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
            }
        }
        dc.setColor(Graphics.COLOR_DK_GRAY, Graphics.COLOR_TRANSPARENT);
        dc.drawText(w / 2, h * 0.84, Graphics.FONT_XTINY, PhoneLink.outbox().size() > 0 ? "Waiting for phone…" : "Tap for actions", Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER);
    }
}

class MainDelegate extends WatchUi.BehaviorDelegate {
    function initialize(view as MainView) {
        BehaviorDelegate.initialize();
    }

    function onSelect() as Boolean {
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
        if (Snapshot.active() != null) {
            menu.addItem(new WatchUi.MenuItem("Stop", Snapshot.activeLine(), :stop, {}));
        }
        menu.addItem(new WatchUi.MenuItem("Earn", "Start an activity", :earn, {}));
        menu.addItem(new WatchUi.MenuItem("Spend", "Start a reward", :spend, {}));
        WatchUi.pushView(menu, new ActionsDelegate(), WatchUi.SLIDE_UP);
    }

    function openList(kind as String) as Void {
        var snap = Snapshot.get();
        var reward = kind.equals("REWARD");
        var items = snap == null ? null : snap[reward ? "rews" : "acts"] as Array?;
        var menu = new WatchUi.Menu2({:title => reward ? "Spend" : "Earn"});
        if (items == null || items.size() == 0) {
            menu.addItem(new WatchUi.MenuItem("Open the phone app", "to sync", :none, {}));
        } else {
            for (var i = 0; i < items.size(); i++) {
                var row = items[i] as Array;
                var sub = reward ? Snapshot.minutes(row[2] as Number) + " available" : null;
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
            if (kind.equals("REWARD") && (r[2] as Number) <= 0) {
                return; // nothing available; the phone would refuse it anyway
            }
            PhoneLink.startSession(kind, r[0] as String, r[1] as String);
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
