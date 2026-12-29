package com.stillm8.openphone

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Runs a short script the AI wrote, so many steps take one answer instead of many. It uses the web engine Android already has, on an empty
 * page without internet, files or anything else of the phone. All a script can do is call [Phone], and that goes by the same rules as
 * every other step.
 */
class Code(private val context: Context) {
    fun interface Phone { fun call(name: String, args: JSONArray): Any? }

    class Result(val value: String, val error: String, val log: List<String>)

    private val main = Handler(Looper.getMainLooper())
    private var page: WebView? = null
    @Volatile private var job: Job? = null

    private inner class Job(val phone: Phone) {
        val end = CountDownLatch(1)
        val log = ArrayList<String>()
        @Volatile var value = ""
        @Volatile var error = ""
        @Volatile var over = ""
    }

    /** What the page can reach. It only ever answers the script that is running. */
    private inner class Bridge {
        @JavascriptInterface fun call(name: String, args: String): String {
            val j = job ?: return """{"e":"stopped"}"""
            if (j.over.isNotEmpty()) return JSONObject().put("e", j.over).toString()
            if (name == "log") { synchronized(j.log) { if (j.log.size < 40) j.log += args.take(300) }; return "{}" }
            return try { JSONObject().put("v", j.phone.call(name, JSONTokener(args).nextValue() as JSONArray) ?: JSONObject.NULL).toString() }
            catch (e: Exception) { JSONObject().put("e", e.message ?: e.javaClass.simpleName).toString() }
        }
        @JavascriptInterface fun done(value: String, error: String) { job?.let { it.value = value.take(MOST); it.error = error.take(400); it.end.countDown() } }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(ready: () -> Unit) {
        page?.let { return ready() }
        page = WebView(context).apply {
            settings.apply { javaScriptEnabled = true; blockNetworkLoads = true; allowFileAccess = false; allowContentAccess = false }
            addJavascriptInterface(Bridge(), "phone")
            webViewClient = object : WebViewClient() {
                private var first = true
                override fun onPageFinished(v: WebView, url: String) { if (first) { first = false; ready() } }
                override fun shouldOverrideUrlLoading(v: WebView, r: android.webkit.WebResourceRequest) = true
                // Without this, a script that breaks the engine would take the whole app along.
                override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean {
                    if (page === v) page = null
                    v.destroy()
                    job?.let { if (it.error.isEmpty()) it.error = it.over.ifEmpty { "The script broke down" }; it.end.countDown() }
                    return true
                }
            }
            loadDataWithBaseURL(null, "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval'\">", "text/html", "utf-8", null)
        }
    }

    /**
     * Runs [code] and waits for it, at most [seconds]. [going] turns false when the user stops the task, and time during which [asking]
     * is true doesn't count, as the user is being asked something then.
     */
    fun run(code: String, args: JSONObject, size: Pair<Int, Int>, seconds: Int, going: () -> Boolean, asking: () -> Boolean, phone: Phone): Result {
        val j = Job(phone)
        job = j
        val started = System.currentTimeMillis()
        main.removeCallbacks(tidy)
        try {
            main.post {
                runCatching { open { page?.evaluateJavascript(wrap(code, args, size), null) } }
                    .onFailure { j.error = "This phone can't run scripts. Use normal steps."; j.end.countDown() }
            }
            var left = seconds * 1000L
            while (!j.end.await(50, TimeUnit.MILLISECONDS)) {
                if (!asking()) left -= 50
                if (j.over.isEmpty() && (left <= 0 || !going())) { j.over = if (going()) "The time is up" else "stopped"; left = 700 }
                else if (j.over.isNotEmpty() && left <= 0) {
                    // It never asks the phone for anything, such as an endless loop, so the engine has to go.
                    j.error = j.over
                    close(); break
                }
            }
            Log.i("OpenPhone", "Script ended after ${System.currentTimeMillis() - started} ms, ok=${j.error.isEmpty()}")
            return Result(j.value, j.error, synchronized(j.log) { j.log.toList() })
        } finally { job = null; main.postDelayed(tidy, 45_000) }
    }

    /** The engine is a process of its own with a lot of memory, so it doesn't stay around. */
    private val tidy = Runnable { if (job == null) close() }

    fun close() = main.post { page?.let { p -> page = null; p.webViewRenderProcess?.terminate(); p.destroy() } }

    companion object {
        const val MOST = 3000
        const val SECONDS = 60

        /** The script with everything it can call around it. */
        fun wrap(code: String, args: JSONObject, size: Pair<Int, Int>) = "(()=>{const args=$args,W=${size.first},H=${size.second};$TOOLS\n" +
            "const show=v=>v===undefined?'':typeof v==='string'?v:JSON.stringify(v);" +
            "let f;try{f=new (Object.getPrototypeOf(async function(){}).constructor)(...Object.keys(api),${JSONObject.quote(code)})}catch(e){phone.done('',String(e));return}" +
            "f(...Object.values(api)).then(v=>phone.done(show(v),''),e=>phone.done('',String(e&&e.message||e)))})()"

        private const val TOOLS = """
let batch=null;
const ask=(n,...a)=>{const r=JSON.parse(phone.call(n,JSON.stringify(a)));if(r.e)throw new Error(r.e);return r.v};
const pt=w=>Array.isArray(w)?{x:Math.round(w[0]),y:Math.round(w[1])}:typeof w==='string'?{label:w}:w&&typeof w==='object'?{x:Math.round(w.x),y:Math.round(w.y),what:w.label}:(()=>{throw new Error('Where? Give a text, an item or [x,y]')})();
const go=(n,...a)=>batch?void batch.push([n,...a]):ask(n,...a);
const xy=w=>{const p=pt(w);if(p.x===undefined)throw new Error('This needs [x,y] or an item');return [p.x,p.y]};
const pic=id=>({id,color:w=>ask('color',id,...xy(w)),diff:(a,b,r=20)=>ask('diff',id,xy(a),id,xy(b),r),changed:(before,w,r=20)=>ask('diff',id,xy(w),before.id,xy(w),r),
 groups:(places,r=20,limit=0.1)=>ask('groups',id,places.map(xy),r,limit)});
const api={args,W,H,
 screen:()=>ask('screen'),
 find:t=>ask('screen').items.find(i=>i.label.toLowerCase().includes(String(t).toLowerCase()))||null,
 findAll:t=>ask('screen').items.filter(i=>t instanceof RegExp?new RegExp(t.source,t.flags.replace('g','')).test(i.label):i.label.toLowerCase().includes(String(t).toLowerCase())),
 tap:(w,o={})=>go('tap',pt(w),o),drag:(a,b,o={})=>go('drag',pt(a),pt(b),o),flick:(a,b,o={})=>go('drag',pt(a),pt(b),{...o,flick:true}),
 swipe:d=>ask('swipe',d),type:(t,into)=>ask('type',String(t),into===undefined?null:pt(into)),enter:()=>ask('enter'),back:()=>ask('back'),home:()=>ask('home'),
 pinch:(z='in',w,o={})=>ask('pinch',z,w===undefined||w===null?null:pt(w),o),volume:(level,of='media')=>ask('volume',level,of),
 press:b=>ask('press',b),open:a=>ask('open',a),wait:ms=>ask('wait',ms),waitFor:(t,ms=3000)=>ask('waitFor',String(t),ms),
 together:f=>{if(batch)return f();batch=[];let b;try{f()}finally{b=batch;batch=null}return b.length?ask('together',b):null},
 look:()=>pic(ask('look')),log:(...v)=>void phone.call('log',v.map(x=>typeof x==='string'?x:JSON.stringify(x)).join(' '))};
"""
    }
}
