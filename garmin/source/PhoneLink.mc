import Toybox.Application;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.Math;
import Toybox.WatchUi;

// Messages to and from the Android app through Garmin Connect.
// Outgoing events are queued in storage and sent one at a time until the phone accepts them.
module PhoneLink {

    var sending as Boolean = false;

    function start() as Void {
        Communications.registerForPhoneAppMessages(new Lang.Method(PhoneLink, :onMessage));
        enqueue({"t" => "hello"});
    }

    function onMessage(msg as Communications.PhoneAppMessage) as Void {
        var data = msg.data;
        if (data instanceof Dictionary && "snap".equals((data as Dictionary)["t"] as Object?)) {
            Snapshot.syncClock((data as Dictionary)["now"] as Number?);
            Snapshot.save(data as Dictionary);
            WatchUi.requestUpdate();
        }
    }

    function startSession(kind as String, targetId as String, name as String) as Void {
        var at = Snapshot.now();
        enqueue({"t" => "start", "id" => newId(), "kind" => kind, "target" => targetId, "at" => at});
        Snapshot.setActive({"kind" => kind, "name" => name, "start" => at, "stop" => null});
    }

    // Buys reward time on the phone. It only counts down while the reward is open there.
    function buy(targetId as String, minutes as Number) as Void {
        enqueue({"t" => "buy", "id" => newId(), "target" => targetId, "minutes" => minutes, "at" => Snapshot.now()});
    }

    // Pause and resume the running activity. The watch shows the change at once; the phone's
    // next snapshot confirms it.
    function pauseSession() as Void {
        var act = Snapshot.active();
        if (act == null || Snapshot.isPaused(act)) {
            return;
        }
        enqueue({"t" => "pause", "at" => Snapshot.now()});
        act["paused"] = Snapshot.elapsed(act);
        Snapshot.setActive(act);
    }

    function resumeSession() as Void {
        var act = Snapshot.active();
        if (!Snapshot.isPaused(act)) {
            return;
        }
        enqueue({"t" => "resume", "at" => Snapshot.now()});
        act = act as Dictionary;
        act["start"] = Snapshot.now() - (act["paused"] as Number);
        act.remove("paused");
        Snapshot.setActive(act);
    }

    function stopSession() as Void {
        enqueue({"t" => "stop", "at" => Snapshot.now()});
        Snapshot.setActive(null);
    }

    function enqueue(event as Dictionary) as Void {
        var queue = outbox();
        queue.add(event);
        // Keep the queue bounded; "hello" pings are the first to go.
        while (queue.size() > 50) {
            queue = queue.slice(1, null);
        }
        Application.Storage.setValue("outbox", queue as Array<Application.Storage.ValueType>);
        flush();
    }

    function outbox() as Array {
        var q = Application.Storage.getValue("outbox");
        return q == null ? [] : q as Array;
    }

    function flush() as Void {
        if (sending) {
            return;
        }
        var queue = outbox();
        if (queue.size() == 0) {
            return;
        }
        sending = true;
        // Stamp the send time so the phone can correct any clock difference left.
        var stored = queue[0] as Dictionary;
        var event = {} as Dictionary;
        var keys = stored.keys();
        for (var i = 0; i < keys.size(); i++) {
            event[keys[i]] = stored[keys[i]];
        }
        event["sent"] = Snapshot.now();
        Communications.transmit(event as Communications.TransmitType, null, new SendListener());
    }

    function onSent() as Void {
        sending = false;
        var queue = outbox();
        if (queue.size() > 0) {
            Application.Storage.setValue("outbox", queue.slice(1, null) as Array<Application.Storage.ValueType>);
        }
        flush();
    }

    function onFailed() as Void {
        // Phone out of range or Garmin Connect busy: keep the event and retry later.
        sending = false;
    }

    // Random UUID v4 so the phone can ignore an event delivered twice.
    function newId() as String {
        var hex = "0123456789abcdef";
        var out = "";
        for (var i = 0; i < 32; i++) {
            var n = Math.rand() % 16;
            if (i == 12) {
                n = 4;
            } else if (i == 16) {
                n = 8 + (n % 4);
            }
            out += hex.substring(n, n + 1);
            if (i == 7 || i == 11 || i == 15 || i == 19) {
                out += "-";
            }
        }
        return out;
    }
}

class SendListener extends Communications.ConnectionListener {
    function initialize() {
        ConnectionListener.initialize();
    }

    function onComplete() as Void {
        PhoneLink.onSent();
    }

    function onError() as Void {
        PhoneLink.onFailed();
    }
}
