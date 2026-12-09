import Toybox.Application;
import Toybox.Lang;
import Toybox.WatchUi;

// Watch side of Time Economy. The phone is the source of truth: the watch only sends
// "start"/"stop" events (queued while out of range) and shows the snapshot the phone sends back.
class TimeEconomyApp extends Application.AppBase {

    function initialize() {
        AppBase.initialize();
    }

    function onStart(state as Dictionary?) as Void {
        PhoneLink.start();
    }

    function onStop(state as Dictionary?) as Void {
    }

    function getInitialView() as [WatchUi.Views] or [WatchUi.Views, WatchUi.InputDelegates] {
        var view = new MainView();
        return [view, new MainDelegate(view)];
    }

    (:glance)
    function getGlanceView() as [WatchUi.GlanceView] or [WatchUi.GlanceView, WatchUi.GlanceViewDelegate] or Null {
        return [new TimeGlance()];
    }
}
