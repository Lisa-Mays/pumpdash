package com.pumpdash.core.tandem

/**
 * Scripts the sign-in web views run on Tandem's own sign-in page, one copy
 * for both phones. [captureScript] reports what the user types so a
 * successful sign-in can be kept; [autoFillScript] types a kept sign-in back
 * in. Fields are found by type and name, which Tandem's page keeps stable;
 * the button by its label, else Enter. Neither changes what the page does.
 */
object TandemSignInScripts {
    /** A JavaScript string literal for [s]. */
    fun jsString(s: String): String = buildString {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                ' ' -> append("\\u2028")
                ' ' -> append("\\u2029")
                else -> append(ch)
            }
        }
        append('"')
    }

    /**
     * Reports the latest email and password typed by calling `sink(username, password)`.
     * [sink] is a JavaScript function expression the platform provides. The two
     * fields live on separate steps, so each call may carry only one of them.
     */
    fun captureScript(sink: String, report: String = "function () {}"): String = """
        (function () {
          var sink = $sink;
          var report = $report;
          function say(m) { try { report(m); } catch (e) {} }
          function v(sel) { var e = document.querySelector(sel); return (e && e.value) ? e.value : ''; }
          var sawEmail = false, sawPass = false;
          function snap() {
            var u = v('input[type=email]') || v('input[name=username]') || v('#email');
            var p = v('input[type=password]');
            if (u && !sawEmail) { sawEmail = true; say('captured email field'); }
            if (p && !sawPass) { sawPass = true; say('captured password field'); }
            if (u || p) { try { sink(u, p); } catch (e) {} }
          }
          document.addEventListener('input', snap, true);
          document.addEventListener('change', snap, true);
        })();
    """.trimIndent()

    /** True while Tandem's OneTrust cookie banner is up (JS expression). */
    private const val BANNER_UP =
        "(function(){var b=document.querySelector('#onetrust-banner-sdk,.onetrust-pc-dark-filter');return !!(b&&b.offsetParent!==null);})()"

    /**
     * Declines the performance cookies on Tandem's cookie banner, so it stops
     * covering the sign-in form (the web view starts with no consent cookie,
     * so the banner shows every time). Reject, not accept: the most
     * privacy-preserving choice. Runs on both the manual and automatic flows.
     */
    fun dismissCookiesScript(report: String = "function () {}"): String = """
        (function () {
          var report = $report;
          function say(m) { try { report(m); } catch (e) {} }
          function visible(el) { return el && el.offsetParent !== null; }
          var ticks = 0;
          var timer = setInterval(function () {
            if (++ticks > 80) { clearInterval(timer); return; }
            var byId = document.querySelector('#onetrust-reject-all-handler');
            if (visible(byId)) { say('declined cookies'); byId.click(); clearInterval(timer); return; }
            var clickable = Array.prototype.slice.call(document.querySelectorAll('button, a'));
            var reject = clickable.filter(function (b) {
              var t = (b.innerText || '').trim();
              if (!visible(b) || !t || t.length > 40) { return false; }
              if (/accept|allow|agree|enable/i.test(t)) { return false; }
              return /^(reject|decline|refuse)/i.test(t) || /necessary only|only necessary/i.test(t);
            });
            if (reject.length) { say('declined cookies: "' + (reject[0].innerText || '').trim().slice(0, 30) + '"'); reject[0].click(); clearInterval(timer); return; }
          }, 250);
        })();
    """.trimIndent()

    /**
     * Types the kept sign-in into Tandem's page and moves it along: the email
     * step, then the password step (which the page may show in place or on a
     * new load; both are handled). Gives up quietly after twenty seconds,
     * leaving the page as it stands for the user.
     */
    fun autoFillScript(username: String, password: String, report: String = "function () {}"): String = """
        (function () {
          var U = ${jsString(username)}, P = ${jsString(password)};
          var report = $report;
          function say(m) { try { report(m); } catch (e) {} }
          var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
          function fill(el, val) {
            setter.call(el, val);
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
          }
          function visible(el) {
            return !!el && !el.disabled && el.type !== 'hidden' && el.getClientRects().length > 0;
          }
          function findEmail() {
            var sels = ['input[type=email]', 'input[name=username]', '#email', 'input[autocomplete=username]', 'input[type=text]'];
            for (var i = 0; i < sels.length; i++) {
              var list = document.querySelectorAll(sels[i]);
              for (var j = 0; j < list.length; j++) { if (visible(list[j])) { return list[j]; } }
            }
            return null;
          }
          function dump() {
            var ins = Array.prototype.slice.call(document.querySelectorAll('input'));
            return ins.map(function (el) {
              return (el.type || '?') + (el.name ? '#' + el.name : '') + (visible(el) ? '' : '(hidden)');
            }).join(', ') || 'none';
          }
          function submit(field, step) {
            var all = Array.prototype.slice.call(document.querySelectorAll('button, input[type=submit]')).filter(visible);
            var named = all.filter(function (b) { return /next|sign in|log in|login|continue|submit/i.test(b.innerText || b.value || ''); });
            var btn = named[0] || (field.form ? field.form.querySelector('button[type=submit], input[type=submit]') : null);
            if (btn) { say(step + ': clicked "' + ((btn.innerText || btn.value || '').trim().slice(0, 20) || 'button') + '"'); btn.click(); return; }
            say(step + ': no button found, pressing Enter (' + all.length + ' buttons on page)');
            field.focus();
            var opts = { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true };
            field.dispatchEvent(new KeyboardEvent('keydown', opts));
            field.dispatchEvent(new KeyboardEvent('keypress', opts));
            field.dispatchEvent(new KeyboardEvent('keyup', opts));
          }
          say('auto-fill started');
          function bannerUp() { return $BANNER_UP; }
          var emailDone = false, passDone = false, countryDone = false, ticks = 0, gaveUp = false, waited = false;
          var timer = setInterval(function () {
            if (++ticks > 80) {
              if (!gaveUp) { gaveUp = true; say('gave up after 20s (email ' + (emailDone ? 'done' : 'not done') + ', password ' + (passDone ? 'done' : 'not done') + '); inputs: ' + dump()); }
              clearInterval(timer); return;
            }
            // Wait for the cookie banner to be declined before touching the form.
            if (bannerUp()) { if (!waited) { waited = true; say('waiting for cookie banner'); } return; }
            // Country screen: no email/password field, but a Continue button. The
            // remembered cookies should have pre-filled the country, so continue past it.
            var hasField = document.querySelector('input[type=email], input[type=password], input[name=username], #email');
            if (!hasField && !countryDone) {
              var cont = Array.prototype.slice.call(document.querySelectorAll('button')).filter(function (b) {
                return visible(b) && /^continue$/i.test((b.innerText || '').trim());
              });
              if (cont.length) { countryDone = true; say('country screen: clicked Continue'); cont[0].click(); }
              return;
            }
            var p = document.querySelector('input[type=password]');
            if (p && visible(p) && !passDone) {
              if (p.value !== P) { fill(p, P); return; }
              passDone = true; submit(p, 'password'); clearInterval(timer); return;
            }
            var u = findEmail();
            if (u && !emailDone && !(p && visible(p))) {
              if (u.value !== U) { fill(u, U); if (!waited) { waited = true; say('found email field (' + (u.type || '?') + (u.name ? '#' + u.name : '') + '), filled it'); } return; }
              emailDone = true; submit(u, 'email');
            }
          }, 250);
        })();
    """.trimIndent()
}
