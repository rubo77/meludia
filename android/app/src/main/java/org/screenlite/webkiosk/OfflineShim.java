package org.screenlite.webkiosk;

import android.webkit.WebView;

/**
 * Injects the offline shim into the game page. The shim waits for the
 * global dataHandler singleton and replaces its server-syncing methods with
 * local implementations backed by window.MeludiaNative. POST bodies are not
 * visible in shouldInterceptRequest, so this bridge is the only way to
 * capture the result payloads.
 */
public final class OfflineShim {
    private OfflineShim() {}

    private static final String SCRIPT =
        "(function(){"
        + "if(window.__meludiaOfflineShim){return;}"
        + "window.__meludiaOfflineShim=true;"
        + "if(window.afkTimer){window.clearTimeout(window.afkTimer);}"
        + "if(typeof window.resetAfkTimer==='function'){window.resetAfkTimer=function(){};}"
        + "var tries=0;"
        + "var timer=window.setInterval(function(){"
        + "tries++;"
        + "if(tries>200){window.clearInterval(timer);return;}"
        + "if(typeof dataHandler==='undefined'||!dataHandler){return;}"
        + "window.clearInterval(timer);"
        + "if(typeof MeludiaNative==='undefined'){return;}"
        + "dataHandler.insertResult=function(moduleId,targetId,exerciseId,stars,score,level,xp,details,callback){"
        + "var payload={module_id:moduleId,target_id:targetId,exercise_id:exerciseId,stars:stars,highscore:score,level:level,xp:xp,details:details};"
        + "var res={badgesEarned:[],diplomeEarned:false};"
        + "try{res=JSON.parse(MeludiaNative.recordResult(JSON.stringify(payload)));}catch(e){}"
        + "if(callback){window.setTimeout(function(){callback(res);},0);}"
        + "return res;"
        + "};"
        + "dataHandler.updateExerciseResult=function(){return 1;};"
        + "dataHandler.pushLastGame=function(){};"
        + "dataHandler.setSocial=function(){return 1;};"
        + "dataHandler.setSurvey=function(){return 1;};"
        + "dataHandler.updateTutoStatus=function(tutoStatus,callback){"
        + "try{MeludiaNative.recordTutoStatus(tutoStatus);}catch(e){}"
        + "if(callback){window.setTimeout(callback,0);}"
        + "return 1;"
        + "};"
        + "},150);"
        + "})();";

    public static void inject(WebView webView) {
        webView.evaluateJavascript(SCRIPT, null);
    }
}
