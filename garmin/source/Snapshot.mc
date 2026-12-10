import Toybox.Application;
import Toybox.Lang;
import Toybox.Time;

// The last state the phone sent, kept in storage so the glance and app show it instantly.
// All times are Unix seconds, all durations seconds (they fit in 32-bit numbers).
(:glance)
module Snapshot {

    function get() as Dictionary? {
        return Application.Storage.getValue("snap") as Dictionary?;
    }

    function save(snap as Dictionary) as Void {
        Application.Storage.setValue("snap", snap as Dictionary<Application.Storage.KeyType, Application.Storage.ValueType>);
    }

    // The phone's clock is the reference: remember how far ours is off whenever a snapshot arrives.
    function syncClock(phoneNow as Number?) as Void {
        if (phoneNow != null) {
            Application.Storage.setValue("skew", phoneNow - Time.now().value());
        }
    }

    // Now in the phone's clock, so start times agree on both screens.
    function now() as Number {
        var skew = Application.Storage.getValue("skew");
        return Time.now().value() + (skew == null ? 0 : skew as Number);
    }

    // Whole points.
    function points() as Number {
        var s = get();
        return (s == null || s["pts"] == null) ? 0 : s["pts"] as Number;
    }

    function active() as Dictionary? {
        var s = get();
        return s == null ? null : s["act"] as Dictionary?;
    }

    // Shown until the phone confirms, so a tap on the watch feels instant.
    function setActive(act as Dictionary?) as Void {
        var s = get();
        if (s == null) {
            s = {};
        }
        s["act"] = act;
        save(s);
    }

    // What's left before rewards unlock today, e.g. "2h work + 30m productive"; null when unlocked.
    function lock() as String? {
        var s = get();
        return s == null ? null : s["lock"] as String?;
    }

    function minutes(seconds as Number) as String {
        if (seconds < 0) {
            seconds = 0;
        }
        var m = seconds / 60;
        if (m >= 60) {
            return (m / 60).format("%d") + "h " + (m % 60).format("%d") + "m";
        }
        return m.format("%d") + "m";
    }

    function clock(seconds as Number) as String {
        if (seconds < 0) {
            seconds = 0;
        }
        var h = seconds / 3600;
        var m = (seconds % 3600) / 60;
        var s = seconds % 60;
        if (h > 0) {
            return h.format("%d") + ":" + m.format("%02d") + ":" + s.format("%02d");
        }
        return m.format("%d") + ":" + s.format("%02d");
    }

    // Seconds an activity has run: frozen while paused ("paused"), else counted up from "start".
    function elapsed(act as Dictionary) as Number {
        if (act["paused"] != null) {
            return act["paused"] as Number;
        }
        return now() - (act["start"] as Number);
    }

    function isPaused(act as Dictionary?) as Boolean {
        if (act == null) {
            return false;
        }
        return act["paused"] != null;
    }

    // One line describing the running session, or null.
    function activeLine() as String? {
        var act = active();
        if (act == null) {
            return null;
        }
        var name = act["name"] as String;
        if (act["stop"] != null) {
            return name + " " + clock((act["stop"] as Number) - now()) + " left";
        }
        return name + " " + clock(elapsed(act)) + (isPaused(act) ? " paused" : "");
    }
}
