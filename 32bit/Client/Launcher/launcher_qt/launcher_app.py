r"""Darkfall Infinite launcher - the main window (PySide6).

  python -I 32bit\Client\Launcher\launcher_qt\launcher_app.py        (dev; the exe runs the same main())

Three actions, all against the SERVER ADDRESS field:
  LOGIN           account API login -> character picker (or "create a new character" = id 0) -> lobby block + java,
                  exactly launcher_core.ClientSession (hidden console, block kept until the client exits)
  CREATE ACCOUNT  in-launcher dialog -> POST /api/account/register
  UPDATE          patch_client against http://<server>:<web>/patch/manifest.json with live progress (launch_logic.PatchRun)
Everything the window does is in launch_logic / api_client / launcher_core; this file is layout and wiring.
"""
import html
import os
import sys
import threading
import time
import traceback

from PySide6.QtCore import Qt, QEasingCurve, QObject, QPoint, QPointF, QPropertyAnimation, QRectF, QTimer, Signal, QUrl
from PySide6.QtGui import QColor, QDesktopServices, QFont, QIcon, QLinearGradient, QPainter, QPainterPath, QPen, QPixmap, \
    QRadialGradient
from PySide6.QtWidgets import (QApplication, QComboBox, QFileDialog, QFrame, QGridLayout, QHBoxLayout, QLabel, QLineEdit,
                               QProgressBar, QScrollArea, QSizePolicy, QSpinBox, QStackedWidget, QVBoxLayout, QWidget)

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import launch_logic as L  # noqa: E402
import server_browser as SB  # noqa: E402  (registers the browser's settings keys)
import delivery as D  # noqa: E402  ([delivery] library, per-server sync, signed self-update; registers its settings keys)
import identity as ID  # noqa: E402  ([1.1.8] one identity record per server: certificate + signing key, trust on first use)
import client64 as X  # noqa: E402  ([1.2] 64-bit servers: their own signed client package, Modern / Classic)
from api_client import ApiClient, ApiError  # noqa: E402
from browser_page import BrowserPage, TabStrip, tip  # noqa: E402
from widgets import (C, SHADOW, AnimButton, DarkDialog, FieldLabel, MessageDialog, Segmented, StatusPill,  # noqa: E402
                     TitleBar, ToggleSwitch, asset, font, label, mix, paint_shadow_frame, qc, set_error, stylesheet)

APP_TITLE = "Darkfall Infinite"
APP_VERSION = "1.2.1"
EARLY_EXIT_S = 10              # [1.1.1] a client that stops with an error within this many seconds gets the diagnosis dialog
TAGLINE = "Darkfall is Now Forever"
W, H = 1040, 690
PANEL_W = 384
STATUS_INTERVAL_MS = 30000


# ==================================================================================================== threading bridge
class Bridge(QObject):
    call = Signal(object)

    def __init__(self):
        super().__init__()
        self.call.connect(lambda fn: fn(), Qt.QueuedConnection)


class Worker:
    """run(fn, ok, err): fn in a daemon thread, ok(result)/err(exc) back on the GUI thread."""

    def __init__(self):
        self.bridge = Bridge()
        self.active = 0

    def post(self, fn):
        try:
            self.bridge.call.emit(fn)
        except RuntimeError:         # the window is gone (closed while a background call was still running)
            pass

    def run(self, fn, ok=None, err=None):
        self.active += 1

        def body():
            try:
                r = fn()
            except Exception as ex:  # noqa: BLE001 - reported to the UI
                L.log.info("background call failed: %s", ex)
                self.post(lambda ex=ex: self._done(err, ex))
            else:
                self.post(lambda r=r: self._done(ok, r))
        threading.Thread(target=body, daemon=True).start()

    def _done(self, cb, v):
        self.active -= 1
        if cb:
            cb(v)


# ==================================================================================================== hero side
class HeroArea(QWidget):
    """Left side: the art, the wordmark and the news card (child)."""

    def __init__(self, parent=None):
        super().__init__(parent)
        self.motd = ""

    def paintEvent(self, _e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setRenderHint(QPainter.TextAntialiasing)
        x0, y0 = 40, 46
        # wordmark: DARKFALL / ---- INFINITE ----
        f1 = font(40, QFont.Bold, 7)
        p.setFont(f1)
        fm1 = p.fontMetrics()
        w1 = fm1.horizontalAdvance("DARKFALL")
        # soft drop shadow (a few offset passes)
        for dx, dy, a in ((0, 3, 70), (0, 2, 90), (1, 1, 110)):
            p.setPen(QColor(0, 0, 0, a))
            p.drawText(QPointF(x0 + dx, y0 + fm1.ascent() + dy), "DARKFALL")
        grad = QLinearGradient(0, y0, 0, y0 + fm1.ascent())
        grad.setColorAt(0, QColor("#ffffff"))
        grad.setColorAt(1, QColor("#c9d3e0"))
        p.setPen(QPen(grad, 1))
        p.drawText(QPointF(x0, y0 + fm1.ascent()), "DARKFALL")
        f2 = font(12, QFont.DemiBold, 11)
        p.setFont(f2)
        fm2 = p.fontMetrics()
        w2 = fm2.horizontalAdvance("INFINITE") - 11
        cx = x0 + w1 / 2.0 - 3
        y2 = y0 + fm1.ascent() + 12
        p.setPen(qc("text_accent"))
        p.drawText(QPointF(cx - w2 / 2.0, y2 + fm2.ascent()), "INFINITE")
        ly = y2 + fm2.ascent() / 2.0 + 2
        for a, b in ((x0 + 4, cx - w2 / 2.0 - 14), (cx + w2 / 2.0 + 14, x0 + w1 - 8)):
            lg = QLinearGradient(a, 0, b, 0)
            lg.setColorAt(0 if a < cx else 1, QColor(59, 130, 246, 0))
            lg.setColorAt(1 if a < cx else 0, QColor(59, 130, 246, 200))
            p.setPen(QPen(lg, 1.4))
            p.drawLine(QPointF(a, ly), QPointF(b, ly))
        p.setFont(font(10, QFont.Normal, 0.4))
        p.setPen(qc("text_dim"))
        p.drawText(QPointF(x0 + 2, y2 + fm2.height() + 26), TAGLINE)
        p.end()


class NewsCard(QFrame):
    """Translucent glass card with the server's news (scrolls)."""

    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(18, 14, 8, 12)
        lay.setSpacing(8)
        head = QHBoxLayout()
        t = QLabel("NEWS")
        t.setFont(font(8, QFont.Bold, 2))
        t.setStyleSheet("color: %s;" % C["text_accent"])
        head.addWidget(t)
        head.addStretch(1)
        self.motd = QLabel("")
        self.motd.setTextFormat(Qt.PlainText)        # server text: never HTML (any listed server can be chosen)
        self.motd.setStyleSheet("color: %s; font-size: 8.5pt;" % C["text_warm"])
        head.addWidget(self.motd)
        head.addSpacing(10)
        lay.addLayout(head)
        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.inner = QWidget()
        self.inner_lay = QVBoxLayout(self.inner)
        self.inner_lay.setContentsMargins(0, 0, 10, 0)
        self.inner_lay.setSpacing(12)
        self.scroll.setWidget(self.inner)
        lay.addWidget(self.scroll, 1)
        self.set_placeholder("Connecting to the server...")

    def _clear(self):
        while self.inner_lay.count():
            it = self.inner_lay.takeAt(0)
            if it.widget():
                it.widget().deleteLater()

    def set_placeholder(self, text):
        self._clear()
        l = label(text, "hint", True)
        self.inner_lay.addWidget(l)
        self.inner_lay.addStretch(1)

    def set_items(self, items):
        self._clear()
        if not items:
            return self.set_placeholder("No news yet.")
        for it in items[:12]:
            box = QWidget()
            v = QVBoxLayout(box)
            v.setContentsMargins(0, 0, 0, 0)
            v.setSpacing(3)
            top = QHBoxLayout()
            top.setSpacing(8)
            d = QLabel(it["date"])
            d.setTextFormat(Qt.PlainText)
            d.setStyleSheet("color: %s; background: rgba(59,130,246,0.16); border-radius: 4px; padding: 1px 6px;"
                            " font-size: 8pt; font-weight: 600;" % C["text_accent"])
            top.addWidget(d)
            tt = QLabel(it["title"])
            tt.setTextFormat(Qt.PlainText)
            tt.setStyleSheet("color: %s; font-size: 10.5pt; font-weight: 600;" % C["text"])
            top.addWidget(tt, 1)
            v.addLayout(top)
            b = label(it["body"], "dim", True)
            b.setTextFormat(Qt.PlainText)
            b.setStyleSheet("color: %s; font-size: 9.5pt;" % C["text_dim"])
            v.addWidget(b)
            self.inner_lay.addWidget(box)
        self.inner_lay.addStretch(1)

    def paintEvent(self, _e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(QPen(QColor(255, 255, 255, 22), 1))
        p.setBrush(QColor(14, 17, 22, 190))
        p.drawRoundedRect(QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5), 10, 10)
        p.end()


# ==================================================================================================== dialogs
class CreateAccountDialog(DarkDialog):
    """Username, password + confirm, optional e-mail. Validates as you type (after the first submit) and on submit;
    the server's own answer is shown in the banner. on_created(username, password) when the account exists."""

    def __init__(self, parent, worker, api_factory, on_created):
        super().__init__(parent, "Create account", 400)
        self.worker, self.api_factory, self.on_created = worker, api_factory, on_created
        self.tried = False
        intro = label("Your account is created on the server you entered. You choose your character in the game.", "dim", True)
        intro.setStyleSheet("color: %s; font-size: 9.5pt;" % C["text_dim"])
        self.body_lay.addWidget(intro)
        self.body_lay.addSpacing(6)
        self.f_user, self.e_user = self._field("Username", "3-16 letters, digits or _")
        self.f_pw, self.e_pw = self._field("Password", "at least 8 characters", password=True)
        self.f_pw2, self.e_pw2 = self._field("Confirm password", "type it again", password=True)
        self.f_mail, self.e_mail = self._field("E-mail (optional)", "for password help later")
        self.banner = QLabel("")
        self.banner.setTextFormat(Qt.PlainText)          # [L2-14] server text (a register error): never rich text
        self.banner.setWordWrap(True)
        self.banner.hide()
        self.body_lay.addWidget(self.banner)
        self.body_lay.addSpacing(8)
        row = QHBoxLayout()
        self.btn_cancel = AnimButton("CANCEL", "secondary", height=40)
        self.btn_cancel.clicked.connect(self.reject)
        self.btn_create = AnimButton("CREATE ACCOUNT", "primary", height=40)
        self.btn_create.clicked.connect(self.submit)
        row.addWidget(self.btn_cancel, 1)
        row.addWidget(self.btn_create, 2)
        self.body_lay.addLayout(row)
        for e in (self.f_user, self.f_pw, self.f_pw2, self.f_mail):
            e.textChanged.connect(self._live)
            e.returnPressed.connect(self.submit)
        self.done_ok = False

    def _field(self, title, placeholder, password=False):
        self.body_lay.addWidget(FieldLabel(title))
        e = QLineEdit()
        e.setPlaceholderText(placeholder)
        if password:
            e.setEchoMode(QLineEdit.Password)
        self.body_lay.addWidget(e)
        err = label("", "error")
        err.setTextFormat(Qt.PlainText)                  # [L2-14] e_user shows the server's "taken" message
        err.hide()
        self.body_lay.addWidget(err)
        return e, err

    def errors(self):
        return {
            "user": L.validate_username(self.f_user.text().strip()),
            "pw": L.validate_password(self.f_pw.text()),
            "pw2": "" if L.validate_password(self.f_pw.text()) else L.validate_password(self.f_pw.text(), self.f_pw2.text()),
            "mail": L.validate_email(self.f_mail.text().strip()),
        }

    def _show_errors(self, errs):
        for key, field, lab in (("user", self.f_user, self.e_user), ("pw", self.f_pw, self.e_pw),
                                ("pw2", self.f_pw2, self.e_pw2), ("mail", self.f_mail, self.e_mail)):
            msg = errs[key]
            set_error(field, bool(msg))
            lab.setText(msg)
            lab.setVisible(bool(msg))
        self.adjustSize()

    def _live(self):
        if self.tried:
            self._show_errors(self.errors())

    def set_banner(self, text, kind):
        col = {"error": ("#f87171", "rgba(239,68,68,0.12)", "rgba(239,68,68,0.35)"),
               "ok": ("#4ade80", "rgba(34,197,94,0.12)", "rgba(34,197,94,0.35)"),
               "info": (C["text_accent"], "rgba(59,130,246,0.12)", "rgba(59,130,246,0.35)")}[kind]
        self.banner.setStyleSheet("color: %s; background: %s; border: 1px solid %s; border-radius: 6px; padding: 8px 10px;"
                                  " font-size: 9.5pt;" % col)
        self.banner.setText(text)
        self.banner.setVisible(bool(text))
        self.adjustSize()

    def submit(self):
        if self.done_ok:
            self.accept()
            return
        self.tried = True
        errs = self.errors()
        self._show_errors(errs)
        if any(errs.values()):
            self.set_banner("", "info")
            return
        try:
            api = self.api_factory()
        except ValueError as ex:
            self.set_banner(str(ex), "error")
            return
        user, pw, mail = self.f_user.text().strip(), self.f_pw.text(), self.f_mail.text().strip()
        self.btn_create.set_busy(True, "CREATING")
        self.btn_create.setEnabled(False)
        for e in (self.f_user, self.f_pw, self.f_pw2, self.f_mail):
            e.setEnabled(False)
        self.set_banner("", "info")
        self.worker.run(lambda: api.register(user, pw, mail), lambda _r: self._ok(user, pw), self._err)

    def _unlock(self):
        self.btn_create.set_busy(False, "CREATE ACCOUNT")
        self.btn_create.setEnabled(True)
        for e in (self.f_user, self.f_pw, self.f_pw2, self.f_mail):
            e.setEnabled(True)

    def _ok(self, user, pw):
        self._unlock()
        self.done_ok = True
        for e in (self.f_pw, self.f_pw2, self.f_mail, self.f_user):
            e.setEnabled(False)
        self.set_banner("Account \"%s\" created. You can log in now." % user, "ok")
        self.btn_create.setText("USE THIS ACCOUNT")
        self.btn_cancel.setText("CLOSE")
        self.on_created(user, pw)

    def _err(self, ex):
        self._unlock()
        msg = str(ex)
        if isinstance(ex, ApiError) and ex.kind == "rejected" and "taken" in msg.lower():
            set_error(self.f_user, True)
            self.e_user.setText(msg)
            self.e_user.show()
        self.set_banner(msg, "error")


class CharacterCard(AnimButton):
    def __init__(self, cid, name, sub):
        super().__init__("", "card", height=56, radius=8)
        self.cid, self.name, self.sub = cid, name, sub
        self.setCheckable(True)

    def _colors(self):
        if self.isChecked():
            return qc("#1c2a42"), qc("#1c2a42"), qc("#1c2a42"), qc("accent"), qc("text")
        return super()._colors()

    def paintEvent(self, e):
        super().paintEvent(e)
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        # avatar circle with the initial (or +)
        c = QPointF(30, self.height() / 2.0)
        p.setPen(Qt.NoPen)
        p.setBrush(qc("accent_dim") if self.cid else qc("#2f353f"))
        p.drawEllipse(c, 16, 16)
        p.setPen(qc("text"))
        p.setFont(font(11, QFont.Bold))
        p.drawText(QRectF(c.x() - 16, c.y() - 16, 32, 32), Qt.AlignCenter, (self.name[:1].upper() if self.cid else "+"))
        p.setFont(font(10.5, QFont.DemiBold))
        p.setPen(qc("text"))
        p.drawText(QRectF(58, 9, self.width() - 70, 20), Qt.AlignLeft | Qt.AlignVCenter, self.name)
        p.setFont(font(8.5))
        p.setPen(qc("text_muted"))
        p.drawText(QRectF(58, 28, self.width() - 70, 18), Qt.AlignLeft | Qt.AlignVCenter, self.sub)
        if self.isChecked():
            p.setPen(QPen(qc("accent"), 2, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
            x, y = self.width() - 26, self.height() / 2.0
            p.drawPolyline([QPointF(x - 5, y), QPointF(x - 1, y + 4), QPointF(x + 6, y - 4)])
        p.end()


class CharacterPicker(DarkDialog):
    """Pick a character (or 'create a new character' = id 0). on_pick(id).

    [1.1.3] multi-character accounts: every character of the account is listed; "Create a new character" is offered only
    while the server allows one more (can_create); at the limit a line says so instead."""

    def __init__(self, parent, account, characters, on_pick, max_characters=0, can_create=True):
        super().__init__(parent, "Choose character", 400)
        self.on_pick = on_pick
        self.body_lay.addWidget(label("Signed in as <b>%s</b>. Who do you want to play?" % html.escape(str(account)), "dim", True))
        self.body_lay.addSpacing(4)
        self.cards = []
        for ch in characters:
            self._add(CharacterCard(ch["id"], ch["name"] or "Character %d" % ch["id"], "Character id %d" % ch["id"]))
        self.limit_note = None
        if can_create:
            sub = "The game opens character creation"
            if max_characters > 0:
                sub = "Opens character creation - %d of %d used" % (len(characters), max_characters)
            self._add(CharacterCard(0, "Create a new character", sub))
        else:
            self.limit_note = label("This account has %d of %d characters, the most this server allows. "
                                    "Pick one of them to play." % (len(characters), max_characters), "dim", True)
            self.body_lay.addWidget(self.limit_note)
        self.cards[0].setChecked(True)
        self.body_lay.addSpacing(8)
        row = QHBoxLayout()
        cancel = AnimButton("CANCEL", "secondary", height=42)
        cancel.clicked.connect(self.reject)
        self.btn_play = AnimButton("PLAY", "primary", height=42, font_size=10.5, spacing=2.5)
        self.btn_play.clicked.connect(self._play)
        row.addWidget(cancel, 1)
        row.addWidget(self.btn_play, 2)
        self.body_lay.addLayout(row)

    def _add(self, card):
        card.clicked.connect(lambda _=False, c=card: self._select(c))
        self.cards.append(card)
        self.body_lay.addWidget(card)

    def _select(self, card):
        for c in self.cards:
            c.setChecked(c is card)

    def mouseDoubleClickEvent(self, e):
        self._play()

    def selected(self):
        for c in self.cards:
            if c.isChecked():
                return c.cid
        return 0

    def _play(self):
        cid = self.selected()
        self.accept()
        self.on_pick(cid)


class _PlainMessage(MessageDialog):
    """MessageDialog whose texts are never read as HTML (they contain a server's name from the public list)."""

    def __init__(self, *a, **k):
        super().__init__(*a, **k)
        for l in self.findChildren(QLabel):
            l.setTextFormat(Qt.PlainText)


class RuntimeDialog(_PlainMessage):
    """[1.1.1] The game needs something Windows does not ship (DirectX 9 d3dx9 DLLs): what is missing, CHECK AGAIN (= accept)
    and CANCEL. [1.1.2] INSTALL DIRECTX downloads Microsoft's web installer, refuses it unless it is validly signed by
    Microsoft Corporation, runs it (UAC prompt, /Q) and checks again - success accepts the dialog (= the game starts).
    MICROSOFT PAGE (the 1.1.1 fallback) opens Microsoft's download page; the dialog stays open."""

    def __init__(self, parent, missing, after_exit=False, worker=None, install="", installer=None):
        names = ", ".join(m["dll"] for m in missing)
        whats = sorted(set(m["what"] for m in missing))
        text = ("%s %s. %s with %s, which Windows 10 and 11 do not include.\n\n"
                "Press INSTALL DIRECTX: the launcher downloads Microsoft's free installer (it only adds the missing old "
                "DirectX files), checks that Microsoft signed it and runs it - Windows asks for permission once. "
                "MICROSOFT PAGE opens the download page instead." % (
                    "The game closed because this PC lacks" if after_exit else "This PC lacks",
                    names, "These files come" if len(missing) > 1 else "It comes", " and ".join(whats)))
        super().__init__(parent, "Missing Windows component",
                         "Install DirectX 9 first" if len(whats) == 1 else "Install the missing components first",
                         text, "warn", "Check again", "Cancel")
        self.worker, self.install, self.installer = worker, install, installer or L.install_directx
        self.urls = sorted(set(m["url"] for m in missing))
        # own row above CHECK AGAIN / CANCEL: INSTALL DIRECTX (the main action) + MICROSOFT PAGE (the fallback)
        row = QHBoxLayout()
        row.setSpacing(8)
        self.btn_install = AnimButton("INSTALL DIRECTX", "primary", height=38)
        self.btn_install.clicked.connect(self.install_directx)
        row.addWidget(self.btn_install, 3)
        self.btn_download = AnimButton("MICROSOFT PAGE", "secondary", height=38)
        self.btn_download.clicked.connect(self.open_download)
        row.addWidget(self.btn_download, 2)
        self.progress = QLabel("")
        self.progress.setTextFormat(Qt.PlainText)
        self.progress.setWordWrap(True)
        self.progress.hide()
        at = self.body_lay.count() - 1                  # before the CHECK AGAIN / CANCEL row
        self.body_lay.insertLayout(at, row)
        self.body_lay.insertWidget(at + 1, self.progress)
        self.body_lay.insertSpacing(at + 2, 6)
        self.opened = []
        self.installing = False
        self.install_result = None          # None | "ok" | "missing" | error text (tests read it)

    def open_download(self):
        for u in self.urls:
            self.opened.append(u)
            if not os.environ.get("DFI_TEST_NO_BROWSER"):
                QDesktopServices.openUrl(QUrl(u))

    def _say(self, text, kind="info"):
        col = {"error": C["danger"], "ok": C["ok"]}.get(kind, C["text_accent"])
        self.progress.setStyleSheet("color: %s; font-size: 9.5pt;" % col)
        self.progress.setText(text)
        self.progress.show()
        self._grow()
        QTimer.singleShot(0, self._grow)    # again once the labels have laid out their wrapped text

    def _grow(self):
        """Grow (never shrink) for the wrapped texts; adjustSize would squeeze the main text."""
        lay = self.layout()
        lay.activate()
        need = max(self.height(), lay.totalHeightForWidth(self.width()), self.sizeHint().height())
        self.setMinimumHeight(need)
        self.resize(self.width(), need)

    def install_directx(self):
        if self.installing or self.worker is None:
            return
        self.installing = True
        for b in (self.btn_install, self.btn_primary, self.btn_download):
            b.setEnabled(False)
        self.btn_install.set_busy(True, "INSTALLING")
        self._say("Starting ...")
        cb = lambda text: self.worker.post(lambda: self._say(text))     # noqa: E731
        self.worker.run(lambda: self.installer(self.install, cb), self._installed, self._failed)

    def _unlock(self):
        self.installing = False
        self.btn_install.set_busy(False, "INSTALL DIRECTX")
        for b in (self.btn_install, self.btn_primary, self.btn_download):
            b.setEnabled(True)

    def _installed(self, still):
        self._unlock()
        if still:
            self.install_result = "missing"
            self._say("The installer finished, but %s is still missing. Try MICROSOFT PAGE, or restart Windows and press "
                      "CHECK AGAIN." % ", ".join(m["dll"] for m in still), "error")
            return
        self.install_result = "ok"
        self._say("DirectX 9 is installed.", "ok")
        L.log.info("DirectX installed from the launcher")
        self.accept()

    def _failed(self, ex):
        self._unlock()
        self.install_result = str(ex)
        L.log.info("DirectX install failed: %s", ex)
        self._say("%s\n\nUse MICROSOFT PAGE to install it by hand." % ex, "error")


class EarlyExitDialog(_PlainMessage):
    """[1.1.1] The client stopped right after starting: the last lines it wrote, in a scrollable monospace box."""

    def __init__(self, parent, rc, text, log_path):
        super().__init__(parent, "Game closed", "The game closed right after starting (code %s)" % rc,
                         "These are the last lines it wrote. The full log is %s" % log_path, "error")
        self.setFixedWidth(620 + 2 * SHADOW)
        from PySide6.QtWidgets import QPlainTextEdit
        self.box = QPlainTextEdit()
        self.box.setReadOnly(True)
        self.box.setPlainText(text or "(the game wrote nothing)")
        self.box.setFont(QFont("Consolas", 9))
        self.box.setFixedHeight(190)
        self.box.setStyleSheet("QPlainTextEdit { background: %s; color: %s; border: 1px solid %s; border-radius: 6px; }"
                               % (qc("input_bg").name(), qc("text").name(), qc("card_border").name()))
        self.body_lay.insertWidget(1, self.box)


# ==================================================================================================== advanced drawer
class IntField(QLineEdit):
    """A number field where empty = 0 (shown as the placeholder: 'auto', '0 = ask')."""
    valueChanged = Signal(int)

    def __init__(self, hi, placeholder):
        super().__init__()
        from PySide6.QtGui import QRegularExpressionValidator
        from PySide6.QtCore import QRegularExpression
        self.hi = hi
        self.setValidator(QRegularExpressionValidator(QRegularExpression(r"\d{0,10}"), self))
        self.setPlaceholderText(placeholder)
        self.setProperty("compact", "true")
        self.textChanged.connect(lambda _t: self.valueChanged.emit(self.value()))

    def value(self):
        t = self.text().strip()
        return min(int(t), self.hi) if t.isdigit() else 0

    def setValue(self, v):
        self.setText(str(int(v)) if int(v) else "")


class AdvancedDrawer(QFrame):
    closed = Signal()

    def __init__(self, parent):
        super().__init__(parent)
        outer = QVBoxLayout(self)
        outer.setContentsMargins(0, 0, 0, 0)
        outer.setSpacing(0)
        head = QHBoxLayout()
        head.setContentsMargins(14, 14, 20, 6)
        self.btn_back = AnimButton("", "titlebar", height=32, radius=6)
        self.btn_back.icon_glyph = "back"
        self.btn_back.setFixedWidth(34)
        self.btn_back.setToolTip("Back")
        self.btn_back.clicked.connect(self.closed.emit)
        head.addWidget(self.btn_back)
        t = label("Settings", "h1")
        head.addWidget(t)
        head.addStretch(1)
        outer.addLayout(head)
        sc = QScrollArea()
        sc.setWidgetResizable(True)
        sc.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        inner = QWidget()
        self.lay = QVBoxLayout(inner)
        self.lay.setContentsMargins(26, 4, 20, 16)
        self.lay.setSpacing(5)
        sc.setWidget(inner)
        outer.addWidget(sc, 1)

        # [1.1.9] what a player needs: display, where the game files live, repair, music. Developer options are folded away.
        self.lay.addWidget(FieldLabel("Display mode"))         # [1.1.4] Source/notes/client_window_size.md section 6
        self.display = Segmented([("windowed", "Windowed"), ("resizable", "Resizable"), ("maximized", "Maximized"),
                                  ("borderless", "Borderless"), ("fullscreen", "Fullscreen")],      # [1.2] + 64-bit modes
                                 font_size=7.6, compact=True)
        self.lay.addWidget(self.display)
        self.lay.addWidget(FieldLabel("Resolution"))
        self.window = QComboBox()
        self.window.setProperty("compact", "true")
        self.lay.addWidget(self.window)
        self.window_hint = label("", "hint", True)
        self.lay.addWidget(self.window_hint)
        self.lay.addSpacing(4)
        self.library = self._path_row("Install folder (game files)", "", folder=True)
        self.lay.addSpacing(6)
        self.btn_repair = AnimButton("REPAIR GAME FILES", "secondary", height=36, font_size=8.5, spacing=1.0)
        self.btn_repair.setToolTip("Check every file of the selected server's game and fetch what is damaged or missing")
        self.lay.addWidget(self.btn_repair)
        self.lay.addSpacing(8)
        self.music = ToggleSwitch("Launcher music")
        self.lay.addWidget(self.music)
        self.minimize = ToggleSwitch("Minimise the launcher while the game runs")
        self.lay.addWidget(self.minimize)
        self.lay.addSpacing(10)
        self.btn_dev = AnimButton("DEVELOPER OPTIONS  \u25be", "ghost", height=26, font_size=8, spacing=0.8, radius=5)
        self.btn_dev.clicked.connect(lambda: self.dev.setVisible(not self.dev.isVisible()))
        self.lay.addWidget(self.btn_dev, 0, Qt.AlignLeft)
        self.dev = QWidget()
        main_lay, self.lay = self.lay, QVBoxLayout(self.dev)
        self.lay.setContentsMargins(0, 4, 0, 0)
        self.lay.setSpacing(5)
        self.lay.addWidget(FieldLabel("Game files"))
        self.delivery = Segmented([("library", "Library"), ("install", "Install folder")])
        self.lay.addWidget(self.delivery)
        self.delivery_hint = label("", "hint", True)
        self.lay.addWidget(self.delivery_hint)
        self.install = self._path_row("Install folder (developer tree)", "the folder with Build, jre and data", folder=True)
        self.java = self._path_row("Java", "bundled: <install>\\jre\\bin\\java.exe", folder=False)
        grid = QGridLayout()
        grid.setHorizontalSpacing(10)
        grid.setVerticalSpacing(5)
        grid.addWidget(FieldLabel("Character id"), 0, 0)
        grid.addWidget(FieldLabel("Game port"), 0, 1)
        grid.addWidget(FieldLabel("Web port"), 0, 2)
        grid.addWidget(FieldLabel("HTTPS port"), 0, 3)
        self.char = self._spin(0, 2147483647, "0 = ask")
        self.game_port = self._spin(0, 65535, "auto")
        self.web_port = self._spin(0, 65535, "auto")
        self.https_port = self._spin(0, 65535, "auto")
        grid.addWidget(self.char, 1, 0)
        grid.addWidget(self.game_port, 1, 1)
        grid.addWidget(self.web_port, 1, 2)
        grid.addWidget(self.https_port, 1, 3)
        self.lay.addLayout(grid)
        self.port_hint = label("", "hint", True)
        self.lay.addWidget(self.port_hint)
        self.lay.addWidget(FieldLabel("Patch URL"))
        self.patch_url = QLineEdit()
        self.patch_url.setProperty("compact", "true")
        self.lay.addWidget(self.patch_url)
        self.tls_pin = QLineEdit()                         # (hidden storage of the selected server's pin; identity.py decides)
        self.tls_pin.setVisible(False)
        self.verify_only = ToggleSwitch("Install-folder update only verifies files")
        self.lay.addWidget(self.verify_only)
        self.logs = self._path_row("Log folder", "", folder=True, open_button=True)
        self.lay = main_lay
        self.lay.addWidget(self.dev)
        self.dev.setVisible(False)
        # (2026-11-01) credits for the Modern client's upscalers (NVIDIA RTX SDKs licence: credit DLSS in the about / credits;
        # AMD FSR 2: MIT notice). The full notices ship as THIRD_PARTY_NOTICES.txt next to the Modern client (DFMirror.exe).
        self.lay.addSpacing(10)
        self.lay.addWidget(FieldLabel("Credits"))
        self.lay.addWidget(label("The Modern client uses NVIDIA DLSS and AMD FidelityFX Super Resolution 2 (FSR 2). "
                                 "NVIDIA, the NVIDIA logo and NVIDIA DLSS are trademarks and/or registered trademarks of "
                                 "NVIDIA Corporation in the U.S. and other countries. AMD FidelityFX Super Resolution 2: "
                                 "Copyright (c) 2022-2023 Advanced Micro Devices, Inc., MIT licence.", "hint", True))
        self.lay.addStretch(1)
        foot = QHBoxLayout()
        foot.setContentsMargins(26, 8, 20, 16)
        self.btn_done = AnimButton("DONE", "primary", height=38)
        self.btn_done.clicked.connect(self.closed.emit)
        foot.addWidget(self.btn_done)
        outer.addLayout(foot)

    def _spin(self, lo, hi, special):
        return IntField(hi, special)

    def _path_row(self, title, placeholder, folder, open_button=False):
        self.lay.addWidget(FieldLabel(title))
        row = QHBoxLayout()
        row.setSpacing(6)
        e = QLineEdit()
        e.setProperty("compact", "true")
        e.setPlaceholderText(placeholder)
        row.addWidget(e, 1)
        b = AnimButton("", "secondary", height=32, radius=6)
        b.icon_glyph = "folder"
        b.setFixedWidth(36)
        b.setToolTip("Open folder" if open_button else "Browse...")
        if open_button:
            b.clicked.connect(lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(e.text() or e.placeholderText())))
        elif folder:
            b.clicked.connect(lambda: self._browse_dir(e))
        else:
            b.clicked.connect(lambda: self._browse_file(e))
        row.addWidget(b)
        self.lay.addLayout(row)
        self.lay.addSpacing(4)
        return e

    def _browse_dir(self, e):
        d = QFileDialog.getExistingDirectory(self, "Choose folder", e.text() or "C:\\")
        if d:
            e.setText(os.path.normpath(d))

    def _browse_file(self, e):
        f, _ = QFileDialog.getOpenFileName(self, "Choose java.exe", e.text() or "C:\\", "java.exe (java.exe);;Programs (*.exe)")
        if f:
            e.setText(os.path.normpath(f))

    def paintEvent(self, _e):
        p = QPainter(self)
        p.setPen(Qt.NoPen)
        p.setBrush(QColor(24, 27, 32, 252))
        p.drawRect(self.rect())
        p.setPen(QPen(qc("card_border"), 1))
        p.drawLine(0, 0, 0, self.height())
        p.end()


# ==================================================================================================== main window
class LauncherWindow(QWidget):
    def __init__(self, settings=None, block_factory=None, autostart=True):
        super().__init__()
        self.setWindowFlags(Qt.Window | Qt.FramelessWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground)
        self.setWindowTitle(APP_TITLE + " Launcher")
        ico = asset("app.ico")
        if os.path.isfile(ico):
            self.setWindowIcon(QIcon(ico))
        self.setFixedSize(W + 2 * SHADOW, H + 2 * SHADOW)
        self.s = settings if settings is not None else L.load_settings()
        self.block_factory = block_factory
        self.worker = Worker()
        self.session = None
        self.patch = None
        self.dialog = None              # the open dialog (tests drive it)
        self.status_info = None         # last /api/status answer (dict) or None
        self.status_error = None
        self._hero_src = QPixmap(asset("hero.png"))
        self._hero = None
        self._build()
        self._load_into_fields()
        self.timer = QTimer(self)
        self.timer.setInterval(STATUS_INTERVAL_MS)
        self.timer.timeout.connect(self.refresh_status)
        self.patch_timer = QTimer(self)
        self.patch_timer.setInterval(150)
        self.patch_timer.timeout.connect(self._patch_tick)
        self.speed = L.SpeedMeter()
        self.sync_cancel = None             # [delivery] a running sync (threading.Event to cancel it)
        self.sync_snap = {}
        self.sync_timer = QTimer(self)
        self.sync_timer.setInterval(150)
        self.sync_timer.timeout.connect(self._sync_tick)
        if autostart:
            self.timer.start()
            QTimer.singleShot(0, lambda: self.refresh_status(news=True))
            # [1.1.9] nothing is downloaded up front: PLAY on a server brings exactly that server's client
            if not self.has_server():
                QTimer.singleShot(0, lambda: self.switch_tab("browser"))   # first run: pick a server
            if L.FROZEN and self.s.get("launcher_updates", True):
                QTimer.singleShot(3000, self.check_launcher_update)
            if self.s.get("launcher_music"):
                QTimer.singleShot(500, lambda: self.set_music(True))

    # ------------------------------------------------------------------ layout
    def _build(self):
        """[1.1.9] Two tabs (PLAY | SERVER BROWSER). The PLAY page shows the selected server (the one picked in the browser /
        last played) with its own account fields and PLAY - no address field, no UPDATE button: PLAY installs / updates the
        client to exactly that server's version, then signs in (Source/notes/launcher_redesign.md). Settings: the gear."""
        root = QVBoxLayout(self)
        root.setContentsMargins(SHADOW, SHADOW, SHADOW, SHADOW)
        root.setSpacing(0)
        self.bar = TitleBar(self)
        self.bar.btn_close.clicked.connect(self.close)
        self.btn_gear = AnimButton("", "titlebar", height=30, radius=5)
        self.btn_gear.icon_glyph = "gear"
        self.btn_gear.setFixedWidth(38)
        self.btn_gear.setToolTip("Settings")
        self.btn_gear.clicked.connect(self.toggle_advanced)
        self.bar.extra.addWidget(self.btn_gear)
        self.tabs = TabStrip([("play", "PLAY"), ("browser", "SERVER BROWSER")])
        self.tabs.changed.connect(self.switch_tab)
        self.bar.layout().insertSpacing(2, 22)
        self.bar.layout().insertWidget(3, self.tabs)
        root.addWidget(self.bar)
        self.pages = QStackedWidget()
        self.play_page = QWidget()
        body = QHBoxLayout(self.play_page)
        body.setContentsMargins(0, 0, 0, 0)
        body.setSpacing(0)
        self.pages.addWidget(self.play_page)
        root.addWidget(self.pages, 1)

        # left: hero + news of the selected server
        self.hero = HeroArea()
        hl = QVBoxLayout(self.hero)
        hl.setContentsMargins(36, 196, 32, 22)
        hl.addStretch(1)
        self.news = NewsCard()
        self.news.setFixedHeight(196)
        hl.addWidget(self.news)
        body.addWidget(self.hero, 1)

        # right: the selected server + its account + PLAY
        self.panel = QWidget()
        self.panel.setFixedWidth(PANEL_W)
        pl = QVBoxLayout(self.panel)
        pl.setContentsMargins(30, 20, 30, 12)
        pl.setSpacing(0)
        namerow = QHBoxLayout()
        self.srv_name = label("", "h1")                    # the selected server's name, one line
        namerow.addWidget(self.srv_name, 1)
        self.sub = label("", "dim")                        # MMO / ARENA ...
        self.sub.setStyleSheet("color: %s; font-size: 9pt; font-weight: 700; letter-spacing: 1px;" % C["text_accent"])
        namerow.addWidget(self.sub, 0, Qt.AlignVCenter)
        pl.addLayout(namerow)
        pl.addSpacing(6)
        subrow = QHBoxLayout()
        subrow.setSpacing(8)
        self.pill = StatusPill()
        self.pill.set_state("checking", "CHECKING")
        subrow.addWidget(self.pill)
        subrow.addStretch(1)
        self.btn_change = AnimButton("CHANGE SERVER", "ghost", height=24, font_size=8, spacing=0.8, radius=5)
        self.btn_change.clicked.connect(lambda: self.switch_tab("browser"))
        subrow.addWidget(self.btn_change)
        pl.addLayout(subrow)
        pl.addSpacing(18)
        self.f_server = QLineEdit(self.panel)                # the selected server's address (picked in the browser, never typed)
        self.f_server.setVisible(False)
        # first run: no server yet -> a friendly prompt
        self.prompt = QWidget()
        pp = QVBoxLayout(self.prompt)
        pp.setContentsMargins(0, 10, 0, 0)
        pp.setSpacing(12)
        t = label("Pick a server to play on. The launcher then installs exactly the game version that server runs.", "dim", True)
        t.setStyleSheet("color: %s; font-size: 10pt;" % C["text_dim"])
        pp.addWidget(t)
        self.btn_pick = AnimButton("OPEN SERVER BROWSER", "primary", height=46, font_size=10.5, spacing=2)
        self.btn_pick.clicked.connect(lambda: self.switch_tab("browser"))
        pp.addWidget(self.btn_pick)
        pl.addWidget(self.prompt)
        self.prompt.setVisible(False)
        self.login_box = QWidget()
        lb = QVBoxLayout(self.login_box)
        lb.setContentsMargins(0, 0, 0, 0)
        lb.setSpacing(0)
        lb.addWidget(FieldLabel("Account on this server"))
        lb.addSpacing(5)
        self.f_user = QLineEdit()
        self.f_user.setPlaceholderText("account name")
        lb.addWidget(self.f_user)
        lb.addSpacing(8)
        self.f_pw = QLineEdit()
        self.f_pw.setEchoMode(QLineEdit.Password)
        self.f_pw.setPlaceholderText("password")
        self.f_pw.setTextMargins(0, 0, 30, 0)
        lb.addWidget(self.f_pw)
        self.btn_eye = AnimButton("", "ghost", self.f_pw, height=28, radius=5)
        self.btn_eye.icon_glyph = "eye"
        self.btn_eye.setFixedWidth(30)
        self.btn_eye.setToolTip("Show password")
        self.btn_eye.clicked.connect(self._toggle_pw)
        for e in (self.f_user, self.f_pw):
            e.returnPressed.connect(self.on_login)
            e.textEdited.connect(lambda _t, w=e: set_error(w, False))
        lb.addSpacing(10)
        row0 = QHBoxLayout()
        self.remember = ToggleSwitch("Remember me")
        self.remember.setToolTip("Keeps this server's account, and the password encrypted for your Windows account (DPAPI)")
        row0.addWidget(self.remember)
        row0.addStretch(1)
        self.btn_create = AnimButton("CREATE ACCOUNT", "ghost", height=28, font_size=8.3, spacing=0.8, radius=5)
        self.btn_create.clicked.connect(self.on_create)
        row0.addWidget(self.btn_create)
        lb.addLayout(row0)
        lb.addSpacing(14)
        # [1.2] 64-bit servers: Modern / Classic, per server; shown only when this server and launcher offer both
        self.variant_box = QWidget()
        vb = QVBoxLayout(self.variant_box)
        vb.setContentsMargins(0, 0, 0, 10)
        vb.setSpacing(5)
        vb.addWidget(FieldLabel("64-bit client"))
        self.variant = Segmented([("modern", "64-bit Modern"), ("classic", "64-bit Classic")])
        self.variant.changed.connect(self._variant_changed)
        vb.addWidget(self.variant)
        self.variant_box.setVisible(False)
        lb.addWidget(self.variant_box)
        self.btn_login = AnimButton("PLAY", "primary", height=50, font_size=12, spacing=4)
        self.btn_login.clicked.connect(self.on_login)
        lb.addWidget(self.btn_login)
        self.btn_update = AnimButton("UPDATE", "secondary", height=40)    # (no UPDATE any more: Settings > Repair game files)
        self.btn_update.clicked.connect(self.on_update)
        self.btn_update.setVisible(False)
        lb.addSpacing(12)
        # the progress strip under PLAY: what happens, size, speed, time left, CANCEL
        self.prog = QWidget()
        pv = QVBoxLayout(self.prog)
        pv.setContentsMargins(0, 0, 0, 0)
        pv.setSpacing(5)
        ph = QHBoxLayout()
        self.prog_title = QLabel("Updating")
        self.prog_title.setStyleSheet("color: %s; font-size: 9pt; font-weight: 600;" % C["text"])
        self.prog_pct = QLabel("0%")
        self.prog_pct.setStyleSheet("color: %s; font-size: 9pt; font-weight: 600;" % C["text_accent"])
        ph.addWidget(self.prog_title)
        ph.addStretch(1)
        ph.addWidget(self.prog_pct)
        pv.addLayout(ph)
        self.bar_prog = QProgressBar()
        self.bar_prog.setRange(0, 1000)
        self.bar_prog.setTextVisible(False)
        pv.addWidget(self.bar_prog)
        pr = QHBoxLayout()
        self.prog_detail = QLabel("")
        self.prog_detail.setTextFormat(Qt.PlainText)     # [L2-14] shows the server's base version / a sync error
        self.prog_detail.setStyleSheet("color: %s; font-size: 8.5pt;" % C["text_muted"])
        pr.addWidget(self.prog_detail, 1)
        self.btn_cancel = AnimButton("CANCEL", "ghost", height=24, font_size=8, spacing=0.8, radius=5)
        self.btn_cancel.clicked.connect(self.cancel_sync)
        self.btn_cancel.setVisible(False)
        pr.addWidget(self.btn_cancel)
        pv.addLayout(pr)
        self.prog.setVisible(False)
        lb.addWidget(self.prog)
        self.inline = QLabel("")                           # errors / states in plain language, right under PLAY
        self.inline.setTextFormat(Qt.PlainText)            # [L2-14] fed by server error text
        self.inline.setWordWrap(True)
        self.inline.setVisible(False)
        lb.addWidget(self.inline)
        pl.addWidget(self.login_box)
        pl.addStretch(1)
        self.version_lbl = QLabel("")
        self.version_lbl.setStyleSheet("color: %s; font-size: 8.5pt;" % C["text_muted"])
        self.version_lbl.setWordWrap(True)
        pl.addWidget(self.version_lbl)
        body.addWidget(self.panel)
        self.browser = BrowserPage(self)
        self.pages.addWidget(self.browser)

        # footer: status line
        self.footer = QWidget()
        self.footer.setFixedHeight(30)
        fl = QHBoxLayout(self.footer)
        fl.setContentsMargins(16, 0, 16, 0)
        self.status_dot = QLabel()
        self.status_dot.setFixedSize(8, 8)
        fl.addWidget(self.status_dot)
        fl.addSpacing(4)
        self.status = QLabel("")
        self.status.setTextFormat(Qt.PlainText)
        self.status.setStyleSheet("color: %s; font-size: 8.8pt;" % C["text_dim"])
        fl.addWidget(self.status, 1)
        self.btn_restart = AnimButton("RESTART TO UPDATE", "ghost", height=24, font_size=8, spacing=0.8, radius=5)
        self.btn_restart.setVisible(False)                  # a downloaded launcher update: one click, never in the way
        self.btn_restart.clicked.connect(self.restart_to_update)
        fl.addWidget(self.btn_restart)
        self.footer_right = QLabel("Launcher %s" % APP_VERSION)
        self.footer_right.setStyleSheet("color: %s; font-size: 8.5pt;" % C["text_muted"])
        fl.addWidget(self.footer_right)
        root.addWidget(self.footer)

        # the settings drawer floats over the panel
        self.drawer = AdvancedDrawer(self)
        self.drawer.closed.connect(self.close_advanced)
        self.drawer.btn_repair.clicked.connect(self.repair_files)
        self.drawer.music.toggled.connect(self.set_music)
        self.drawer.hide()
        self.drawer_anim = QPropertyAnimation(self.drawer, b"pos", self)
        self.drawer_anim.setDuration(240)
        self.drawer_anim.setEasingCurve(QEasingCurve.OutCubic)
        self.set_status("Ready.", "info")

    def has_server(self):
        """[1.1.9] Is there a server to play (picked in the browser / last played)? A library player's default 127.0.0.1 is none."""
        a = (self.s.get("server_address") or "").strip()
        if not a:
            return False
        return a != L.DEFAULT_ADDRESS or D.mode(self.s) != "library"

    def show_server(self):
        """The PLAY page's server header: name, mode, players (from its status), or the first-run prompt."""
        on = self.has_server()
        self.prompt.setVisible(not on)
        self.login_box.setVisible(on)
        self.pill.setVisible(on)
        self.btn_change.setVisible(on)
        if not on:
            self.srv_name.setText("Welcome")
            self.sub.setText("")
            self.version_lbl.setText("")
            self.news.set_placeholder("Pick a server: its news shows here.")
            return
        st = self.status_info or {}
        key = SB.pin_key(self.s.get("server_address") or "", self.s.get("game_port_override", 0))
        name = getattr(self, "_browser_names", {}).get(key) or st.get("name") or \
            ((SB.recent_record(self.s, key) or {}).get("name")) or self.s.get("server_address")
        fm = self.srv_name.fontMetrics()
        self.srv_name.setText(fm.elidedText(name, Qt.ElideRight, PANEL_W - 120))
        self.srv_name.setToolTip(tip("%s (%s)" % (name, self.s.get("server_address"))))
        x64 = X.server_client(st) if st else None
        self.server_x64 = x64 if X.is_x64(x64) else None
        self.sub.setText(" \u00b7 ".join(t for t in ((st.get("mode") or "").upper(), "64-BIT" if self.server_x64 else "") if t))
        self._show_variants()

    def _show_variants(self):
        """[1.2] the Modern / Classic choice: only for a 64-bit server where more than one is offered (Classic is hidden
        until the setting x64_classic is on, and a server may allow Modern only)."""
        info = getattr(self, "server_x64", None)
        opts = X.offered(self.s, info) if info else []
        self.variant_box.setVisible(len(opts) > 1)
        if info:
            v, _msg = X.choose_variant(self.s, self._server_key(), info)
            for k, b in self.variant.buttons.items():
                b.setEnabled(k in opts)
            if v:
                self.variant.blockSignals(True)
                self.variant.set_value(v)
                self.variant.blockSignals(False)

    def _server_key(self):
        return SB.pin_key(self.s.get("server_address") or "", self.s.get("game_port_override", 0))

    def _variant_changed(self, v):
        X.remember_variant(self.s, self._server_key(), v)
        L.save_settings(self.s)
        self._update_version()

    def resizeEvent(self, e):
        super().resizeEvent(e)
        r = self.f_pw.rect()
        self.btn_eye.move(r.right() - 33, (r.height() - 28) // 2)
        if self.drawer.isVisible() and self.drawer_anim.state() != QPropertyAnimation.Running:
            self.drawer.setGeometry(self._drawer_rect())
        self._hero = None

    def showEvent(self, e):
        super().showEvent(e)
        r = self.f_pw.rect()
        self.btn_eye.move(r.right() - 33, (r.height() - 28) // 2)

    # ------------------------------------------------------------------ painting
    def _inner(self):
        return QRectF(self.rect()).adjusted(SHADOW, SHADOW, -SHADOW, -SHADOW)

    def paintEvent(self, _e):
        p = QPainter(self)
        inner = self._inner()
        paint_shadow_frame(self, p, inner, 10)
        path = QPainterPath()
        path.addRoundedRect(inner, 10, 10)
        p.setClipPath(path)
        # hero art, scaled to cover, cached
        if self._hero is None and not self._hero_src.isNull():
            self._hero = self._hero_src.scaled(int(inner.width()), int(inner.height()), Qt.KeepAspectRatioByExpanding,
                                               Qt.SmoothTransformation)
        if self._hero is not None:
            p.drawPixmap(inner.topLeft(), self._hero)
        else:
            g = QLinearGradient(0, inner.top(), 0, inner.bottom())
            g.setColorAt(0, QColor("#0b0e14"))
            g.setColorAt(1, QColor("#1c2434"))
            p.fillRect(inner, g)
        # darken towards the panel and the bottom
        g = QLinearGradient(inner.left(), 0, inner.right() - PANEL_W, 0)
        g.setColorAt(0, QColor(8, 10, 14, 70))
        g.setColorAt(0.5, QColor(8, 10, 14, 0))
        g.setColorAt(1, QColor(8, 10, 14, 60))
        p.fillRect(inner, g)
        # title bar strip
        tb = QRectF(inner.left(), inner.top(), inner.width(), self.bar.height())
        p.fillRect(tb, QColor(14, 16, 20, 170))
        p.setPen(QPen(QColor(255, 255, 255, 18), 1))
        p.drawLine(QPointF(tb.left(), tb.bottom() + 0.5), QPointF(tb.right(), tb.bottom() + 0.5))
        # right panel
        pr = QRectF(inner.right() - PANEL_W, tb.bottom() + 1, PANEL_W, inner.height() - tb.height() - self.footer.height() - 1)
        p.fillRect(pr, QColor(22, 25, 30, 236))
        p.setPen(QPen(QColor(255, 255, 255, 20), 1))
        p.drawLine(QPointF(pr.left() + 0.5, pr.top()), QPointF(pr.left() + 0.5, pr.bottom()))
        # accent hairline at the top of the panel
        ag = QLinearGradient(pr.left(), 0, pr.right(), 0)
        ag.setColorAt(0, QColor(59, 130, 246, 0))
        ag.setColorAt(0.5, QColor(59, 130, 246, 160))
        ag.setColorAt(1, QColor(59, 130, 246, 0))
        p.setPen(QPen(ag, 1.5))
        p.drawLine(QPointF(pr.left(), pr.top() + 0.75), QPointF(pr.right(), pr.top() + 0.75))
        # footer
        fr = QRectF(inner.left(), inner.bottom() - self.footer.height(), inner.width(), self.footer.height())
        p.fillRect(fr, QColor(12, 14, 18, 235))
        p.setPen(QPen(QColor(255, 255, 255, 18), 1))
        p.drawLine(QPointF(fr.left(), fr.top() + 0.5), QPointF(fr.right(), fr.top() + 0.5))
        p.setClipping(False)
        p.setPen(QPen(qc("window_border"), 1))
        p.setBrush(Qt.NoBrush)
        p.drawRoundedRect(inner.adjusted(0.5, 0.5, -0.5, -0.5), 10, 10)
        p.end()

    # ------------------------------------------------------------------ settings <-> fields
    def _load_into_fields(self):
        s = self.s
        self._pin_key = SB.seed_pin(s)          # the pin in the settings belongs to the saved address
        self.f_server.setText(s.get("server_address") or L.DEFAULT_ADDRESS)
        self._load_account(SB.pin_key(s.get("server_address") or "", s.get("game_port_override", 0)))
        d = self.drawer
        d.install.setText(s.get("install_dir", ""))
        d.delivery.set_value(D.mode(s))
        d.library.setText(s.get("library_dir", ""))
        d.library.setPlaceholderText(D.library_dir(dict(s, library_dir="")))
        d.delivery.changed.connect(lambda _k: (self._update_hints(), self._update_version()))
        d.java.setText(s.get("java_path", ""))
        d.display.set_value(L.display_choice(s))
        d.char.setValue(int(s.get("character_override", 0)))
        d.game_port.setValue(int(s.get("game_port_override", 0)))
        d.web_port.setValue(int(s.get("web_port_override", 0)))
        d.https_port.setValue(int(s.get("https_port_override", 0)))
        d.patch_url.setText(s.get("patch_url_override", ""))
        d.tls_pin.setText(s.get("tls_pin", ""))
        d.verify_only.setChecked(bool(s.get("verify_only")))
        d.music.setChecked(bool(s.get("launcher_music")))
        d.minimize.setChecked(bool(s.get("minimize_on_play", True)))
        d.logs.setText(s.get("log_dir", ""))
        d.logs.setPlaceholderText(L.core.app_dir())
        self._fill_window_modes()
        for w in (d.game_port, d.web_port, d.https_port):
            w.valueChanged.connect(self._update_hints)
        d.install.textChanged.connect(lambda _t: self._update_hints())
        d.window.currentIndexChanged.connect(lambda _i: self._update_hints())
        d.display.changed.connect(lambda _k: (self._fill_window_modes(), self._update_hints()))
        self._update_hints()
        self._update_version()
        self.show_server()

    def _fill_window_modes(self):
        """The resolution list of the chosen display mode: borderless = the desktop only (list disabled), windowed = the
        sizes smaller than the desktop, fullscreen = every adapter size. Keeps the current pick when it fits."""
        d = self.drawer
        choice = d.display.value() or L.display_choice(self.s)
        dm = L.display_mode_of({"display_mode": choice})   # resizable -> the window sizes; maximized -> no size (fills the screen)
        cur = (d.window.currentData() if d.window.count() else None) or self.s.get("window_mode", "")
        d.window.blockSignals(True)
        d.window.clear()
        i = -1
        try:
            desktop, modes = L.list_window_modes()
            self.desktop = desktop
            for w, h, _hz in L.sizes_for(dm, desktop, modes):
                d.window.addItem("%d x %d%s" % (w, h, "   (desktop)" if (w, h) == tuple(desktop) else ""), "%dx%d" % (w, h))
            i = d.window.findData(L.plan_display(dict(self.s, display_mode=dm, window_mode=cur or ""), desktop, modes)[1])
        except Exception as ex:  # noqa: BLE001 - not on Windows / no display
            L.log.info("display modes unavailable: %s", ex)
            self.desktop = None
        if d.window.count() == 0:
            d.window.addItem("the game's own size", "")
        d.window.setCurrentIndex(max(0, i))
        d.window.setEnabled(dm != "borderless" and choice != "maximized" and d.window.count() > 1)
        d.window.blockSignals(False)

    def collect(self):
        """Fields -> self.s (does not save)."""
        s, d = self.s, self.drawer
        s["server_address"] = self.f_server.text().strip()
        s["account"] = self.f_user.text().strip()
        s["remember_account"] = True        # the name is always kept; the password only with Remember me
        s["remember_password"] = self.remember.isChecked()
        s["install_dir"] = d.install.text().strip() or L.default_install()
        dm = d.delivery.value()
        if dm and dm != D.mode(dict(s, delivery_mode="auto")):
            s["delivery_mode"] = dm              # only an explicit choice that differs from "auto" is stored
        elif dm:
            s["delivery_mode"] = "auto"
        s["library_dir"] = d.library.text().strip()
        s["java_path"] = d.java.text().strip()
        s["display_mode"] = d.display.value() or L.display_choice(s)
        if s["display_mode"] != "borderless":          # borderless is always the desktop; keep the last window/fullscreen size
            s["window_mode"] = d.window.currentData() or ""
        s["window_fullscreen"] = s["display_mode"] == "fullscreen"
        s["character_override"] = int(d.char.value())
        s["game_port_override"] = int(d.game_port.value())
        s["web_port_override"] = int(d.web_port.value())
        s["https_port_override"] = int(d.https_port.value())
        s["patch_url_override"] = d.patch_url.text().strip()
        # [server browser] certificate pins are kept PER SERVER (server_pins): a new address brings its own pin (or none =
        # trust on first use), so switching servers never checks one server against another server's certificate
        key = SB.pin_key(s["server_address"], s["game_port_override"])
        if key and key != getattr(self, "_pin_key", key):
            d.tls_pin.setText((s.get("server_pins") or {}).get(key, ""))
        if key:
            self._pin_key = key
        s["tls_pin"] = d.tls_pin.text().strip()
        if key:
            pins = dict(s.get("server_pins") or {})
            pin = L.tlspin.normalize(s["tls_pin"])
            if pin:
                pins[key] = pin
            else:
                pins.pop(key, None)
            s["server_pins"] = pins
        s["verify_only"] = d.verify_only.isChecked()
        s["launcher_music"] = d.music.isChecked()
        s["minimize_on_play"] = d.minimize.isChecked()
        s["log_dir"] = d.logs.text().strip()
        return s

    def _load_account(self, key):
        """[1.1.9] accounts are per server: the remembered account (+ password) of server key, else the last global one
        (settings of older launchers) for the server they belonged to."""
        s = self.s
        rec = (s.get("server_accounts") or {}).get(key or "")
        if rec is None and key and key == SB.pin_key(s.get("server_address") or "", s.get("game_port_override", 0)):
            rec = {"account": s.get("account", "") if s.get("remember_account") else "",
                   "password_dpapi": s.get("password_dpapi", "") if s.get("remember_password") else "",
                   "remember": bool(s.get("remember_password"))}
        rec = rec or {}
        self.f_user.setText(rec.get("account", ""))
        self.remember.setChecked(bool(rec.get("remember")))
        pw = ""
        if rec.get("remember") and rec.get("password_dpapi"):
            try:
                pw = L.unprotect_password(rec["password_dpapi"])
            except (OSError, ValueError):
                pw = ""
        self.f_pw.setText(pw)
        for w in (self.f_user, self.f_pw):
            set_error(w, False)

    def save(self, password=None):
        s = self.collect()
        if not s["remember_password"]:
            s["password_dpapi"] = ""
        elif password is not None:
            try:
                s["password_dpapi"] = L.protect_password(password)
            except OSError as ex:
                L.log.warning("DPAPI failed: %s", ex)
                s["password_dpapi"] = ""
        key = SB.pin_key(s.get("server_address") or "", s.get("game_port_override", 0))
        if key and key != SB.pin_key(L.DEFAULT_ADDRESS, 0):          # [1.1.9] this server's own account
            accs = dict(s.get("server_accounts") or {})
            old = accs.get(key) or {}
            accs[key] = {"account": s["account"], "remember": s["remember_password"],
                         "password_dpapi": (s["password_dpapi"] if password is not None else old.get("password_dpapi", ""))
                         if s["remember_password"] else ""}
            s["server_accounts"] = accs
        try:
            L.save_settings(s)
        except OSError as ex:
            self.set_status("Could not save settings: %s" % ex, "error")

    def address(self):
        """Parsed address from the fields, or None (field marked, status set)."""
        s = self.collect()
        try:
            a = L.address_from_settings(s)
            set_error(self.f_server, False)
            return a
        except ValueError as ex:
            set_error(self.f_server, True)
            self.set_status(str(ex), "error")
            return None

    def _update_hints(self):
        d = self.drawer
        s = dict(self.s)
        s["game_port_override"], s["web_port_override"] = d.game_port.value(), d.web_port.value()
        s["https_port_override"] = d.https_port.value()
        s["server_address"] = self.f_server.text().strip()
        s["patch_url_override"] = ""
        s["tls_pin"] = ""
        try:
            a = L.address_from_settings(s)
            d.port_hint.setText("Game %s:%d  -  accounts + patches %s (HTTPS)  -  clan window %s:%d"
                                % (a.host, a.game_port, a.api_base.rstrip("/"), a.host, a.web_port))
            d.patch_url.setPlaceholderText(a.patch_url)
        except ValueError as ex:
            d.port_hint.setText(str(ex))
        if d.delivery.value() == "library":
            d.delivery_hint.setText("Every server gets its own game folder in the library, built from one shared copy of the "
                                    "official files; LOGIN syncs it first. Servers can add data only, never code.")
        else:
            d.delivery_hint.setText("The game runs from the install folder below (UPDATE patches it); a remote server with its own data (an arena) gets its own game folder.")
        d.delivery_hint.setStyleSheet("color: %s;" % C["text_muted"])
        dm = d.display.value() or L.display_choice(self.s)
        d.window_hint.setText({
            "resizable": "64-bit client: a window you can resize (starts at this size). The 32-bit client opens a normal window.",
            "maximized": "64-bit client: a normal window with a title bar, maximized to fill the screen's work area. The 32-bit "
                         "client opens a normal window.",
            "borderless": "A window without a frame that covers the whole screen at its own resolution: Alt+Tab "
                          "switches away instantly, no mode change.",
            "windowed": "A normal window with a title bar; it is always smaller than the screen.",
            "fullscreen": "Exclusive fullscreen: the screen switches to this resolution while the game has focus.",
        }.get(dm, "") + " Applied before every start (in-game Options > Video included).")
        d.window_hint.setStyleSheet("color: %s;" % C["text_muted"])

    def _update_version(self):
        if getattr(self, "server_x64", None):           # [1.2] a 64-bit server: its 64-bit play folder
            k = self._server_key()
            st = D.load_json(os.path.join(D.library_dir(self.s), "servers", D.server_id(k), X.STATE)) if k else None
            self.version_lbl.setText(("Your 64-bit client: %s (%s)" % (st.get("base_version"), X.C.TITLES.get(st.get("variant"), "?")))
                                     if st else "64-bit server - PLAY downloads its 64-bit client.")
            return
        if D.mode(self.s) == "library":
            st = None
            k = SB.pin_key(self.s.get("server_address", ""), self.s.get("game_port_override", 0))
            if k:
                st = D.load_json(os.path.join(D.library_dir(self.s), "servers", D.server_id(k), "state.json"))
            self.btn_update.badge = False
            self.btn_update.setToolTip("Sync and repair this server's game files")
            self.btn_update.update()
            self.version_lbl.setText(("Your client: %s%s" % (st.get("base_version"), (" + server files %s" % st["content_version"])
                                                             if st.get("content_version") else ""))
                                     if st else "Not installed for this server yet - PLAY downloads exactly its client.")
            return
        v = L.installed_version(self.s)
        txt = ("Dev install: %s" if L.is_dev_tree(self.s.get("install_dir", "")) else "Installed: %s") % v
        if self.status_info and self.status_info.get("version") and v != self.status_info["version"]:
            txt += "   -   server: %s" % self.status_info["version"]
            self.btn_update.badge = True
            self.btn_update.setToolTip("An update is available (%s)" % self.status_info["version"])
        else:
            self.btn_update.badge = False
            self.btn_update.setToolTip("Check and download the game files")
        self.btn_update.update()
        self.version_lbl.setText(txt)

    # ------------------------------------------------------------------ status
    def _status_auto_ok(self):
        return getattr(self, "status_auto", True) or getattr(self, "status_kind", "info") == "info"

    def set_status(self, text, kind="info", auto=False):
        inl = getattr(self, "inline", None)
        if inl is not None:
            show = kind in ("error", "warn") or (kind == "busy" and not (self.prog.isVisible() if hasattr(self, "prog") else False))
            inl.setVisible(bool(text) and show)
            inl.setText(text if show else "")
            inl.setStyleSheet("color: %s; font-size: 8.8pt; padding: 4px 0;" % (
                C["danger"] if kind == "error" else C["warn"] if kind == "warn" else C["text_dim"]))
        self.status_auto = auto
        col = {"ok": C["ok"], "error": C["danger"], "warn": C["warn"], "busy": C["accent"]}.get(kind, C["text_muted"])
        self.status_dot.setStyleSheet("background: %s; border-radius: 4px;" % col)
        self.status.setText(text)
        self.status.setToolTip(tip(text))
        self.status_kind = kind
        L.log.info("status [%s] %s", kind, text)

    def _toggle_pw(self):
        show = self.f_pw.echoMode() == QLineEdit.Password
        self.f_pw.setEchoMode(QLineEdit.Normal if show else QLineEdit.Password)
        self.btn_eye.icon_glyph = "eye_off" if show else "eye"
        self.btn_eye.setToolTip("Hide password" if show else "Show password")
        self.btn_eye.update()

    def _server_edited(self):
        if self.address():
            self.save()
            self._update_hints()
            self.refresh_status(news=True)

    def refresh_status(self, news=False):
        if hasattr(self, "prompt") and not self.has_server():
            self.show_server()
            return                                           # [1.1.9] no server yet: nothing to ask
        a = self.address()
        if a is None:
            self.pill.set_state("offline", "BAD ADDRESS")
            return
        api = a.api(timeout=6)
        if not self.status_info:
            self.pill.set_state("checking", "CHECKING")
        self.worker.run(api.status, lambda r: self._status_ok(a, r), lambda ex: self._status_err(a, ex))
        if news:
            self.worker.run(api.news, self.news.set_items,
                            lambda ex: self.news.set_placeholder("No news: the server does not answer right now."))

    def _status_ok(self, a, r):
        self.status_info, self.status_error = r, None
        self.show_server()
        n = r["online"]
        if r.get("frontend") == "down":          # the real gate reports whether the game Frontend (21000) is up
            self.pill.set_state("warn", "GAME SERVER DOWN")
        else:
            self.pill.set_state("online", "ONLINE  \u00b7  %d PLAYER%s" % (n, "" if n == 1 else "S"))
        self.pill.setToolTip(tip("%s %s at %s" % (r["name"], r["version"], a.api_base)))
        self.news.motd.setText(r["motd"])
        self._update_version()
        if self._status_auto_ok():
            self.set_status("Connected to %s (%s:%d), server version %s." % (r["name"], a.host, a.game_port, r["version"] or "?"), "info", auto=True)

    def _status_err(self, a, ex):
        self.status_info, self.status_error = None, ex
        if isinstance(ex, ApiError) and ex.kind == "tls":
            self.pill.set_state("warn", "IDENTITY CHANGED")     # [1.1.8] not the certificate seen on the last visit
        elif isinstance(ex, ApiError) and ex.kind != "offline":
            self.pill.set_state("warn", "NO ACCOUNT API")      # the web gate answers, but without /api/status
        else:
            self.pill.set_state("offline", "OFFLINE")
        self.pill.setToolTip(tip(str(ex)))
        self.news.motd.setText("")
        self._update_version()
        if self._status_auto_ok():
            self.set_status("This server does not answer right now. Try again later, or pick another server.", "warn", auto=True)
            L.log.info("server status: %s", ex)

    # ------------------------------------------------------------------ busy helpers
    def _busy(self, on):
        for w in (self.f_server, self.f_user, self.f_pw):
            w.setEnabled(not on)

    def running(self):
        return self.session is not None and self.session.running()

    def show_dialog(self, dlg, on_finish=None):
        self.dialog = dlg
        if on_finish:
            dlg.finished.connect(on_finish)
        dlg.finished.connect(lambda _r: setattr(self, "dialog", None) if self.dialog is dlg else None)
        dlg.center_on(self)
        dlg.open()
        return dlg

    def message(self, title, heading, text, kind="error", primary="OK", secondary=None, on_finish=None):
        return self.show_dialog(MessageDialog(self, title, heading, text, kind, primary, secondary), on_finish)

    # ------------------------------------------------------------------ LOGIN
    def on_login(self):
        """[1.1.9] PLAY: (1) the client this server needs (refused before anything is sent when it cannot be played),
        (2) download / update the client to exactly that version (library), (3) sign in, (4) character, (5) launch."""
        if self.running():
            self.set_status("The game is already running.", "warn")
            return
        if self.patch is not None or self.sync_cancel is not None:
            self.set_status("Wait for the download to finish (or cancel it).", "warn")
            return
        if not self.has_server():
            self.switch_tab("browser")
            self.set_status("Pick a server in the Server Browser first.", "warn")
            return
        a = self.address()
        if a is None:
            return
        user, pw = self.f_user.text().strip(), self.f_pw.text()
        bad = False
        if not user:
            set_error(self.f_user, True)
            bad = True
        if not pw:
            set_error(self.f_pw, True)
            bad = True
        if bad:
            self.set_status("Enter your account name and password for this server.", "error")
            return
        self.save(pw)
        self.btn_login.set_busy(True, "PLAY")
        self.btn_login.setEnabled(False)
        self._busy(True)
        self.set_status("Checking %s ..." % a.host, "busy")
        api = a.api()
        s0 = self.collect()

        key = self._server_key()

        def job():
            st = None
            try:
                st = api.status()
                req = D.requirement(st)
            except ApiError as ex:
                if ex.kind == "tls":
                    raise
                req = None
            except Exception:  # noqa: BLE001 - an older / unreachable status: no requirement (the sync / login report problems)
                req = None
            x64 = X.server_client(st)                     # [1.2] missing = the 32-bit client (every older server)
            if X.is_x64(x64):
                variant, why = X.choose_variant(s0, key, x64)
                if variant is None:
                    raise ApiError(why, "client")
                return None, "x64", "", "x64", (x64, variant)
            act, have, msg = D.compare_client(s0, a, req)
            if act == "refuse":
                raise ApiError(msg, "client")
            # [L2-17] launch_mode may ask the server for its content list (30 s timeout, retries): never on the GUI thread
            return req, act, msg, D.launch_mode(s0, a, req=req)
        self.worker.run(job, lambda r: self._play_checked(a, user, pw, *r), lambda ex: self._login_err(a, user, pw, ex))

    def _play_checked(self, a, user, pw, req, act, msg, lm, x64=None):
        self.server_req = req
        s0 = self.collect()
        self._play_ctx = None
        if x64 is not None:                              # [1.2] the server's 64-bit package (installed on the first PLAY)
            info, variant = x64
            self.server_x64 = info
            X.remember_variant(self.s, self._server_key(), variant)
            self.btn_login.set_busy(True, "PLAY")
            self.run_sync(a, lambda r: self._synced(a, user, pw, r, None), self._login_reset, x64=variant,
                          note="Updating the %s client of %s ..." % (X.C.TITLES[variant], a.host))
            return
        if lm == "library":
            ui = None if D.mode(s0) == "library" else s0.get("install_dir")
            self.btn_login.set_busy(True, "PLAY")
            self.run_sync(a, lambda r: self._synced(a, user, pw, r, ui), self._login_reset, req=req,
                          note=msg if act == "sync" else "")
            return
        if act == "warn":
            self.set_status(msg, "warn")
        self._sign_in(a, user, pw)

    def _synced(self, a, user, pw, r, ui):
        req = getattr(self, "server_req", None)
        # STRICT: never a client on another base than the server's (the server re-published while we synced: once more)
        if req is not None and req.get("base_sha256") and r.get("base_sha") and r["base_sha"] != req["base_sha256"]:
            self._login_reset()
            self.set_status("This server switched to a new client version while you were updating - press PLAY again.", "warn")
            return
        self._play_ctx = (r["play"], ui, r)
        self._sign_in(a, user, pw)

    def _sign_in(self, a, user, pw):
        self.btn_login.set_busy(True, "PLAY")
        self.set_status("Signing in at %s ..." % a.host, "busy")
        api = a.api()
        self.worker.run(lambda: api.login(user, pw), lambda r: self._login_ok(a, user, pw, r),
                        lambda ex: self._login_err(a, user, pw, ex))

    IDENTITY_TEXT = ("This server's identity changed since you last played. This can mean it was moved, reinstalled, or "
                     "taken over. Continue only if you trust it.")

    def identity_changed(self, a, ex=None, retry=None):
        """[1.1.8] The ONE warning a player ever sees about keys/certificates (identity.py): Continue stores the new identity."""
        key = ID.key_of(a.host, a.game_port)

        def done(res):
            if not res:
                self.set_status("Not connected: %s's identity changed." % a.host, "warn")
                return
            def finish():
                L.log.info("identity of %s accepted by the player (%s)", key, ex.what if ex is not None else "certificate")
                self.refresh_status(news=True)
                if retry:
                    retry()
                else:
                    self.set_status("%s is trusted again. Press LOGIN." % a.host, "ok")

            if ex is not None and (ex.what in ("signing key", "unsigned") or (ex.what == "certificate" and ex.new)):
                try:
                    if ex.what == "signing key":
                        ID.accept(key, sign=ex.new)
                    elif ex.what == "unsigned":
                        ID.accept(key, sign="")
                    else:
                        ID.accept(key, cert=ex.new)
                except OSError as e:
                    self.set_status("Cannot save the server's identity: %s" % e, "warn")
                    return
            else:
                # [L2-17] the certificate has to be read from the server: a network call, so off the GUI thread
                def got(cert):
                    try:
                        ID.accept(key, cert=cert)
                    except OSError as e:
                        self.set_status("Cannot reach %s: %s" % (a.host, e), "warn")
                        return
                    finish()
                self.worker.run(lambda: L.tlspin.probe(a.host, a.https_port), got,
                                lambda e: self.set_status("Cannot reach %s: %s" % (a.host, e), "warn"))
                return
            finish()
        self.message("Server identity", "This server's identity changed", self.IDENTITY_TEXT, "warn", "Continue", "Cancel", done)

    def _login_reset(self):
        self.btn_login.set_busy(False, "PLAY")
        self.btn_login.setEnabled(True)
        self._busy(False)

    def _login_ok(self, a, user, pw, r):
        self.s["last_server"] = SB.pin_key(self.s.get("server_address") or "", self.s.get("game_port_override", 0))
        self.save(pw)
        chars = r["characters"]
        override = int(self.s.get("character_override", 0))
        if override:
            self.set_status("Signed in. Using character id %d (Advanced)." % override, "ok")
            return self._launch(a, user, pw, override)
        if not chars:
            self.set_status("Signed in. No character yet - the game opens character creation.", "ok")
            return self._launch(a, user, pw, 0)
        self.set_status("Signed in as %s. Choose a character." % r["account"], "ok")
        picked = []

        def pick(cid):
            picked.append(cid)
            self._launch(a, user, pw, cid)

        self.show_dialog(CharacterPicker(self, r["account"], chars, pick, r.get("max_characters", 0), r.get("can_create", True)),
                         lambda _res: (not picked) and (self._login_reset(), self.set_status("Login cancelled.", "info")))

    def _login_err(self, a, user, pw, ex):
        if isinstance(ex, ApiError) and ex.kind == "client":
            # [1.1.7] another game client: refused before LOGIN (no password sent, nothing started)
            self._login_reset()
            self.set_status(str(ex), "error")
            self.message("Wrong client", "This server needs a different client", str(ex))
            return
        if isinstance(ex, ApiError) and ex.kind == "tls":
            # [1.1.8] the certificate changed since the last visit: say so plainly, the player decides (no password was sent)
            self._login_reset()
            self.set_status("Not signed in: this server's identity changed since you last played.", "warn")
            self.identity_changed(a, getattr(ex, "identity", None))
            return
        if isinstance(ex, ApiError) and ex.kind == "rejected":
            self._login_reset()
            set_error(self.f_pw, True)
            self.set_status(str(ex), "error")
            self.f_pw.setFocus()
            self.f_pw.selectAll()
            return
        self.set_status(str(ex), "warn")
        cid = int(self.s.get("character_override", 0))

        def done(res):
            if res:
                self._launch(a, user, pw, cid)
            else:
                self._login_reset()
                self.set_status("Login cancelled: the account service did not answer.", "warn")

        self.message("Account service", "The account service did not answer",
                     "%s\n\nYou can still start the game: the game server checks your username and password itself. "
                     "Character: %s." % (ex, "id %d" % cid if cid else "selection / creation in the game"),
                     "warn", "Play anyway", "Cancel", done)

    def _launch(self, a, user, pw, cid):
        """[1.1.9] the client was synced BEFORE the sign-in (_play_checked): start it from that play folder."""
        ctx = getattr(self, "_play_ctx", None)
        if ctx is not None:
            play, ui, _r = ctx
            return self._launch_game(a, user, pw, cid, play, ui_install=ui)
        self._launch_game(a, user, pw, cid)

    def client_token(self, s, play):
        """[1.1.9] the lobby token the Frontend's client check reads: dfi1:<base id> of exactly the files started."""
        ctx = getattr(self, "_play_ctx", None)
        if play and ctx is not None and ctx[2].get("base_sha"):
            return "dfi1:" + ctx[2]["base_sha"][:16]
        if L.is_dev_tree(s.get("install_dir", "")):
            return "dfi1:dev"
        req = getattr(self, "server_req", None)
        if req and req.get("base_sha256") and L.installed_version(s) == req.get("base"):
            return "dfi1:" + req["base_sha256"][:16]
        return s.get("token") or "TOKEN-A"

    def _launch_game(self, a, user, pw, cid, play=None, repaired=False, ui_install=None):
        ctx = getattr(self, "_play_ctx", None)
        if play and ctx is not None and ctx[2].get("client_type") == "x64":
            return self._launch_x64(a, user, pw, cid, ctx[2], repaired)
        s = self.collect()
        if play:
            s = D.play_settings(s, play, ui_install)
        else:
            try:                                 # [1.1.6] the clan / journal pages of the selected server (install folder)
                if D.render_install_client_cfg(s["install_dir"], a.host, a.web_port):
                    L.log.info("client config: BrowserUrlBase -> http://%s:%d/", a.host, a.web_port)
            except OSError as ex:
                L.log.info("client config not updated: %s", ex)
        probs = L.launch_problems(s, cid)
        if probs and play and not repaired:
            # [1.1.2] library mode: something is missing in the play folder (e.g. the New UI override\ was deleted) - repair
            # it from the signed files (sync with verify) and try once more; the game never starts without the New UI
            L.log.info("play folder incomplete (%s): repairing", "; ".join(probs))
            self.set_status("Repairing the game files (%s) ..." % probs[0], "busy")
            self.run_sync(a, lambda r: (setattr(self, "_play_ctx", (r["play"], ui_install, r)),
                                        self._launch_game(a, user, pw, cid, r["play"], repaired=True, ui_install=ui_install)),
                          self._login_reset,
                          verify=True, req=getattr(self, "server_req", None))
            return
        if probs:
            self._login_reset()
            self.set_status("The game cannot start: %s" % probs[0], "error")
            self.message("Cannot start", "The game files are not complete",
                         "\n".join("\u2022 " + p for p in probs) + (
                             "\n\nThe repair did not bring them back. Press UPDATE, or check the connection to the official "
                             "download server." if play else "\n\nCheck Advanced > Install folder, or press UPDATE."))
            return
        missing = L.missing_runtimes(s["install_dir"])    # [1.1.1] DirectX 9 d3dx9 DLLs (a fresh Windows 11 has none)
        if missing:
            self._login_reset()
            self.set_status("The game needs %s - install DirectX 9 (see the dialog)." % ", ".join(m["dll"] for m in missing),
                            "warn")
            L.log.info("runtime check: missing %s", [m["dll"] for m in missing])
            self.show_dialog(RuntimeDialog(self, missing, worker=self.worker, install=s["install_dir"]),
                             lambda res: res and self._launch_game(a, user, pw, cid, play, repaired, ui_install))
            return
        try:                                     # [1.1.4] display mode -> registry + every character's video options
            dm, msgs = L.apply_display(s)
            for m in msgs:
                L.log.info("display mode %s: %s", dm, m)
            if dm == "borderless" and L.borderless_supported(s["install_dir"]) is False:
                L.log.info("display mode: this install's sfmiddleware.dll has no borderless patch yet - the game opens "
                           "the largest framed window instead (it comes with the next client update)")
        except (ValueError, OSError) as ex:
            self._login_reset()
            self.set_status("Display mode: %s" % ex, "error")
            self.message("Display mode", "That display mode will not work", str(ex) + "\n\nPick another one in Advanced.")
            return
        self.btn_login.set_busy(True, "STARTING")
        self.set_status("Starting the game ...", "busy")
        try:                                     # [server browser] Recently played: this server, now, with this account
            key = SB.pin_key(s["server_address"], s.get("game_port_override", 0))
            name = getattr(self, "_browser_names", {}).get(key) or ((self.status_info or {}).get("name") or "")
            SB.mark_played(self.s, s["server_address"], s.get("game_port_override", 0), user, name)
            self.save(pw if self.remember.isChecked() else None)
        except (ValueError, OSError) as ex:
            L.log.info("recent servers not updated: %s", ex)
        s = dict(s, token=self.client_token(s, play))
        sess = L.make_session(s, a, user, pw, cid, lambda k, t: self.worker.post(lambda: self._session_event(k, t)),
                              block_factory=self.block_factory)
        sess.relaunch = lambda: self._launch_game(a, user, pw, cid, play, ui_install=ui_install)
        self.session = sess
        self.worker.run(sess.start, lambda _r: None, self._launch_err)

    def _launch_x64(self, a, user, pw, cid, r, repaired=False):
        """[1.2] the 64-bit client from its play folder (Client64Session: same lobby block, the package's own command)."""
        s = self.collect()
        probs = X.launch_problems64(r["play"], r["launch"], r["variant"])
        if probs and not repaired:
            L.log.info("64-bit play folder incomplete (%s): repairing", "; ".join(probs))
            self.set_status("Repairing the game files (%s) ..." % probs[0], "busy")
            self.run_sync(a, lambda r2: (setattr(self, "_play_ctx", (r2["play"], None, r2)),
                                         self._launch_x64(a, user, pw, cid, r2, repaired=True)),
                          self._login_reset, verify=True, x64=r["variant"])
            return
        if probs:
            self._login_reset()
            self.set_status("The game cannot start: %s" % probs[0], "error")
            self.message("Cannot start", "The game files are not complete", "\n".join("\u2022 " + p for p in probs))
            return
        self.btn_login.set_busy(True, "STARTING")
        self.set_status("Starting the %s client ..." % X.C.TITLES[r["variant"]], "busy")
        try:
            key = SB.pin_key(s["server_address"], s.get("game_port_override", 0))
            name = getattr(self, "_browser_names", {}).get(key) or ((self.status_info or {}).get("name") or "")
            SB.mark_played(self.s, s["server_address"], s.get("game_port_override", 0), user, name)
            self.save(pw if self.remember.isChecked() else None)
        except (ValueError, OSError) as ex:
            L.log.info("recent servers not updated: %s", ex)
        sess = X.make_session64(s, a, user, pw, cid, lambda k, t: self.worker.post(lambda: self._session_event(k, t)), r,
                                block_factory=self.block_factory)
        sess.relaunch = lambda: self._launch_x64(a, user, pw, cid, r)
        self.session = sess
        self.worker.run(sess.start, lambda _r: None, self._launch_err)

    def _launch_err(self, ex):
        self.session = None
        self._login_reset()
        msg = "%s: %s" % (type(ex).__name__, ex)
        if "getaddrinfo" in str(ex) or "11001" in str(ex):
            msg = "The server address could not be resolved (%s)." % ex
        self.set_status("The game did not start - %s" % msg, "error")
        self.message("Cannot start", "The game did not start", msg)

    def _session_event(self, kind, text):
        if kind == "started":
            self._started_at = time.time()
            self.btn_login.set_busy(False, "PLAYING")
            self.btn_login.setEnabled(False)
            self.btn_update.setEnabled(False)
            pid = self.session.proc.pid if self.session and self.session.proc else "?"
            self.set_status("Game running (pid %s). Good hunting in Agon." % pid, "ok")
            if self.s.get("minimize_on_play", True) and self.isVisible():
                self.showMinimized()
        elif kind == "exited":
            rc = self.session.returncode if self.session else None
            self._login_reset()
            self.btn_update.setEnabled(True)
            if self.isMinimized():
                self.showNormal()
            if rc in (0, None):
                self.set_status("Game closed.", "info")
            elif self.session is not None and time.time() - getattr(self, "_started_at", 0) < EARLY_EXIT_S:
                self._early_exit(self.session, rc)            # [1.1.1] closed right after starting: say why if we can
            else:
                self.set_status("Game exited with code %s - see client_stdout.log in %s" % (rc, L.log_dir_for(self.s)), "warn")
        elif kind == "block":
            L.log.info("session: %s", text)
            if text.startswith("warning"):
                self.set_status(text, "warn")

    def _early_exit(self, sess, rc):
        """The client stopped within EARLY_EXIT_S seconds with an error: a missing Windows component, else its last lines."""
        install = sess.s.get("install_dir", "")
        missing = L.missing_runtimes(install)
        if missing:
            self.set_status("The game closed: this PC lacks %s (DirectX 9)." % ", ".join(m["dll"] for m in missing), "warn")
            relaunch = getattr(sess, "relaunch", None)
            self.show_dialog(RuntimeDialog(self, missing, after_exit=True, worker=self.worker, install=install),
                             lambda res: res and relaunch and relaunch())
            return
        text = L.client_failure_text(sess.stdout_path, install)
        L.log.info("client exited early with code %s:\n%s", rc, text)
        sid = D.partial_play_folder(install)
        if sid:
            # [1.1.7] this server's file list left official files out: be safe, its next sync brings the whole base
            full = list(self.s.get("full_files_servers") or [])
            if sid not in full:
                full.append(sid)
                self.s["full_files_servers"] = full
                L.save_settings(self.s)
            L.log.info("early exit from a reduced play folder (%s): the next LOGIN syncs the whole official base", sid)
            text = ("This server's game folder held only the files the server lists; the next LOGIN downloads ALL official "
                    "game files for it.\n\n" + (text or ""))
        self.set_status("The game exited with code %s right after starting - see the details." % rc, "error")
        self.show_dialog(EarlyExitDialog(self, rc, text, sess.stdout_path))

    # ------------------------------------------------------------------ CREATE ACCOUNT
    def on_create(self):
        def api_factory():
            a = L.address_from_settings(self.collect())
            return a.api()

        def created(user, pw):
            self.f_user.setText(user)
            self.f_pw.setText(pw)
            self.set_status("Account %s created. Press LOGIN." % user, "ok")
            self.save(pw)

        if self.address() is None:
            return
        self.show_dialog(CreateAccountDialog(self, self.worker, api_factory, created))

    # ------------------------------------------------------------------ UPDATE
    def on_update(self):
        if self.patch is not None or self.sync_cancel is not None:
            return
        if self.running():
            self.set_status("Close the game before updating.", "warn")
            return
        a = self.address()
        if a is None:
            return
        s = self.collect()
        if getattr(self, "server_x64", None):           # [1.2] a 64-bit server: sync + repair its 64-bit play folder
            v, why = X.choose_variant(s, self._server_key(), self.server_x64)
            if v is None:
                self.set_status(why, "error")
                return
            self.save()
            self.run_sync(a, lambda r: None, lambda: None, verify=True, x64=v)
            return
        if D.mode(s) == "library":                       # [delivery] sync + repair (every linked file checked)
            self.save()
            self.run_sync(a, lambda r: None, lambda: None, verify=True)
            return
        self.save()
        try:
            argv = L.patch_argv_for(s, a)
        except ValueError as ex:
            self.set_status(str(ex), "error")
            return
        self.patch_lines = []
        verify = bool(s.get("verify_only"))
        self.patch_verify = verify
        self.patch = L.PatchRun(argv, lambda line: self.patch_lines.append(line),
                                lambda rc: self.worker.post(lambda: self._patch_done(rc)))
        self.speed = L.SpeedMeter()
        self.prog.setVisible(True)
        self.bar_prog.setValue(0)
        self._bar_color(None)
        self.prog_title.setText("Verifying files" if verify else "Updating")
        self.prog_pct.setText("0%")
        self.prog_detail.setText("Contacting %s" % a.manifest_url)
        self.btn_update.set_busy(True, "VERIFYING" if verify else "UPDATING")
        self.btn_update.setEnabled(False)
        self.btn_login.setEnabled(False)
        self.set_status("%s from %s" % ("Verifying files against" if verify else "Updating", a.manifest_url), "busy")
        self.patch.start()
        self.patch_timer.start()

    def _patch_tick(self):
        if self.patch is None:
            return
        snap = self.patch.probe.snapshot()
        frac = self.patch.probe.fraction()
        self.bar_prog.setValue(int(frac * 1000))
        self.prog_pct.setText("%d%%" % int(frac * 100))
        bps = self.speed.sample(snap["bytes"])
        if snap["phase"] in ("starting",):
            return
        if snap["phase"] == "verifying" or (snap["phase"] == "verified" and not snap["files_total"]):
            self.prog_title.setText("Checking files")
            self.prog_detail.setText("%s of %s files checked" % (format(snap["verified"], ","), format(snap["verify_total"], ",")))
        elif snap["phase"] == "downloading":
            self.prog_title.setText("Downloading")
            self.prog_detail.setText("%d of %d files  \u00b7  %s of %s  \u00b7  %s/s" % (
                snap["files"], snap["files_total"], L.human_bytes(snap["bytes"]), L.human_bytes(snap["bytes_total"]),
                L.human_bytes(bps)))

    def _bar_color(self, kind):
        col = {"warn": C["warn"], "danger": C["danger"]}.get(kind)
        self.bar_prog.setStyleSheet("QProgressBar::chunk { background: %s; border-radius: 3px; }" % col if col else "")
        self.prog_pct.setStyleSheet("color: %s; font-size: 9pt; font-weight: 600;" % (col or C["text_accent"]))

    def _patch_done(self, rc):
        self.patch_timer.stop()
        snap = self.patch.probe.snapshot() if self.patch else {}
        lines = getattr(self, "patch_lines", [])
        self.patch = None
        self.btn_update.set_busy(False, "UPDATE")
        self.btn_update.setEnabled(True)
        self.btn_login.setEnabled(True)
        self._update_version()
        err = next((l.strip() for l in reversed(lines) if l.strip().startswith(("ERROR", "manifest fetch failed", "  FAILED"))
                    or "Errno" in l or "urlopen error" in l), "")
        verify = getattr(self, "patch_verify", False)
        self.bar_prog.setValue(1000 if rc == 0 else self.bar_prog.value())
        if rc == 0:
            self.prog_pct.setText("100%")
            self.prog_title.setText("Up to date")
            nfiles = snap.get("files_total", 0)
            self.prog_detail.setText(("%d file(s) downloaded, %s" % (nfiles, L.human_bytes(snap.get("bytes", 0))))
                                     if nfiles and not verify else "%s files verified" % format(snap.get("verify_total", 0), ","))
            self.set_status("Game files are up to date (%s)." % L.installed_version(self.s), "ok")
        elif verify and rc == 1 and snap.get("files_total"):
            self.prog_title.setText("Files differ")
            self.bar_prog.setValue(1000)
            self.prog_pct.setText("%d to fix" % snap["files_total"])
            self._bar_color("warn")
            self.prog_detail.setText("%d file(s) missing or changed. Turn off verify-only and press UPDATE." % snap["files_total"])
            self.set_status("%d file(s) differ from the server's version." % snap["files_total"], "warn")
        else:
            self.prog_title.setText("Update failed")
            self.prog_pct.setText("")
            self._bar_color("danger")
            self.prog_detail.setText(err[:120] or "exit code %s" % rc)
            self.set_status("Update failed: %s" % (err or "exit code %s" % rc), "error")
        L.log.info("patch finished rc=%s; last lines: %s", rc, " | ".join(lines[-6:]))

    # ------------------------------------------------------------------ DELIVERY (library mode)
    def cancel_sync(self):
        if self.sync_cancel is not None:
            self.sync_cancel.set()
            self.set_status("Cancelling ...", "warn")

    def repair_files(self):
        """[1.1.9] Settings > Repair game files: re-check every file of the selected server's folder."""
        self.close_advanced()
        a = self.address()
        if a is None:
            return
        if getattr(self, "server_x64", None):
            return self.on_update()                         # [1.2] a 64-bit server: its 64-bit play folder
        if D.launch_mode(self.collect(), a, req=getattr(self, "server_req", None)) != "library":
            return self.on_update()                         # an install folder: the install patcher's verify
        self.run_sync(a, lambda r: self.set_status("Game files of %s checked and repaired (%d fetched)." % (a.host, r["downloaded"]),
                                                   "ok"), lambda: None, verify=True, req=getattr(self, "server_req", None),
                      note="Repairing the game files of %s ..." % a.host)

    def _sync_ui(self, on, title=""):
        self.btn_update.setEnabled(not on)
        self.btn_login.setEnabled(not on)
        self.btn_cancel.setVisible(on)
        if on:
            self.btn_update.set_busy(True, "SYNCING")
            self.prog.setVisible(True)
            self.bar_prog.setValue(0)
            self._bar_color(None)
            self.prog_title.setText(title)
            self.prog_pct.setText("0%")
            self.prog_detail.setText("")
            self.sync_snap = {}
            self.speed = L.SpeedMeter()
            self.sync_timer.start()
        else:
            self.sync_timer.stop()
            self.btn_update.set_busy(False, "UPDATE")

    def run_sync(self, a, on_ok, on_fail, verify=False, req=None, note="", x64=None):
        """Sync the play folder of server a (library mode) with live progress; on_ok(result) / on_fail() on the GUI thread.
        [1.2] x64 = the variant ("modern" / "classic"): the server's 64-bit package instead (client64.sync_client64)."""
        if self.sync_cancel is not None:
            return
        import threading as _t
        s = self.collect()
        self.save()
        self.sync_cancel = _t.Event()
        self._sync_ui(True, "Syncing game files")
        self.prog_detail.setText("Checking %s ..." % a.host)
        self.set_status(note or ("Syncing the game files of %s ..." % a.host), "busy")
        if note:
            self.prog_detail.setText(note[:120])
        cancel = self.sync_cancel

        def cb(snap):
            self.sync_snap = snap
        # [1.2.1] the manifest SHA-256 the server's status names: a stale fingerprint (another manifest) means the full check
        exp = str((getattr(self, "server_x64", None) or {}).get("base_sha256") or "")
        job = ((lambda: X.sync_client64(s, a, x64, cb, cancel, verify, expect_sha=exp)) if x64
               else (lambda: D.sync_server(s, a, cb, cancel, verify, req)))
        self.worker.run(job, lambda r: self._sync_done(r, None, on_ok, on_fail), lambda ex: self._sync_done(None, ex, on_ok, on_fail))

    def install_base(self):
        """First run in library mode: the official game files (signed) into the library."""
        if self.sync_cancel is not None:
            return
        import threading as _t
        s = self.collect()
        self.sync_cancel = _t.Event()
        self._sync_ui(True, "Installing Darkfall Infinite")
        self.prog_detail.setText("Contacting the official download server ...")
        self.set_status("Installing the game files from the official download server ...", "busy")
        cancel = self.sync_cancel

        def cb(snap):
            self.sync_snap = snap
        self.worker.run(lambda: D.first_run(s, cb, cancel),       # [1.1.7] skipped for a server that lists its files
                        lambda r: self._sync_done(r, None, lambda _r: None, lambda: None),
                        lambda ex: self._sync_done(None, ex, lambda _r: None, lambda: None))

    def _sync_tick(self):
        snap = self.sync_snap or {}
        ph = snap.get("phase", "")
        bps = self.speed.sample(snap.get("bytes", 0))
        if ph == "downloading" and snap.get("bytes_total"):
            frac = 0.05 + 0.85 * min(1.0, snap["bytes"] / float(snap["bytes_total"]))
            left = snap["bytes_total"] - snap["bytes"]
            eta = ("  \u00b7  %s left" % L.human_duration(left / bps)) if bps and bps > 1024 and left > 0 else ""
            self.prog_detail.setText("%s of %s  \u00b7  %s/s%s" % (
                L.human_bytes(snap["bytes"]), L.human_bytes(snap["bytes_total"]), L.human_bytes(bps), eta))
            self.prog_title.setText("Downloading")
        elif ph.startswith("assembling") and snap.get("files_total"):
            frac = 0.9 + 0.1 * min(1.0, snap["files"] / float(snap["files_total"]))
            self.prog_title.setText("Preparing the game folder")
            self.prog_detail.setText("%s of %s files" % (format(snap["files"], ","), format(snap["files_total"], ",")))
        elif ph in ("cleaning up", "done"):
            frac = 1.0
        else:
            frac = 0.03
            if ph:
                self.prog_detail.setText(ph[:1].upper() + ph[1:] + " ...")
        self.bar_prog.setValue(int(frac * 1000))
        self.prog_pct.setText("%d%%" % int(frac * 100))

    def _sync_done(self, r, ex, on_ok, on_fail):
        self.sync_cancel = None
        self._sync_ui(False)
        if ex is not None:
            refused = isinstance(ex, D.SyncError) and ex.kind == "refused"
            mismatch = isinstance(ex, D.SyncError) and ex.kind == "mismatch"
            if isinstance(ex, D.SyncError) and ex.kind == "identity":
                self.prog_title.setText("Identity changed")
                self.prog_pct.setText("")
                self._bar_color("danger")
                self.prog_detail.setText("")
                on_fail()
                a = self.address()
                if a is not None:
                    self.identity_changed(a, getattr(ex, "identity", None))
                self._update_version()
                return
            self.prog_title.setText("Refused" if refused else ("Wrong client" if mismatch else "Sync failed"))
            self.prog_pct.setText("")
            self._bar_color("danger")
            self.prog_detail.setText(str(ex)[:120])
            self.set_status(("Not started - " if (refused or mismatch) else "Sync failed: ") + str(ex), "error")
            if mismatch:
                self.show_dialog(_PlainMessage(self, "Wrong client", "This server needs a different client", "%s\n\nThe game was not "
                                               "started (it would hang on the loading screen with the wrong client)." % ex,
                                               "error", "OK"))
            if refused:
                self.show_dialog(_PlainMessage(self, "Server refused", "This server's files were refused",
                                               "%s\n\nThe server's file list is broken or unsafe (a file that does not match its "
                                               "listed SHA-256, or a path outside the game folder). The game was not started." % ex,
                                               "error", "OK"))
            on_fail()
            self._update_version()
            return
        self.bar_prog.setValue(1000)
        self.prog_pct.setText("100%")
        self._bar_color(None)
        if r.get("skipped"):
            self.prog_title.setText("Ready")
            self.prog_detail.setText("This server lists the game files it needs")
            self.set_status("This server lists the game files it needs - LOGIN downloads exactly those.", "ok")
        elif r.get("installed"):
            self.prog_title.setText("Installed")
            self.prog_detail.setText("Official game files %s" % r["base_version"])
            self.set_status("Darkfall Infinite %s is installed. Choose a server and press LOGIN." % r["base_version"], "ok")
        else:
            self.prog_title.setText("Up to date")
            self.prog_detail.setText("%s  \u00b7  %d downloaded" % (r["base_version"], r["downloaded"]))
            self.set_status("Game files of this server are up to date (%s%s%s)." % (
                r["base_version"], (" + server content %s" % r["content_version"]) if r["content_version"] else "",
                (", %d official files this server does not need left out" % r["partial"]) if r.get("partial") else ""), "ok")
        self._update_version()
        on_ok(r)

    def _update_ready(self, v):
        self.btn_restart.setText("RESTART TO UPDATE (%s)" % v)
        self.btn_restart.setVisible(True)
        L.log.info("launcher %s downloaded and verified; it starts at the next start (or RESTART TO UPDATE)", v)

    def restart_to_update(self):
        """Start the launcher again (its start hands over to the newest verified version) and close this one."""
        if self.running() or self.sync_cancel is not None:
            self.set_status("Finish the game / download first.", "warn")
            return
        try:
            import subprocess
            subprocess.Popen([sys.executable] + ([] if L.FROZEN else [os.path.abspath(__file__)]),
                             cwd=os.path.dirname(sys.executable), creationflags=getattr(subprocess, "DETACHED_PROCESS", 0))
        except OSError as ex:
            self.set_status("Could not restart: %s" % ex, "error")
            return
        self.close()

    def set_music(self, on):
        """[1.1.9] Settings > Launcher music: one quiet track looped through Windows' own MCI player (no extra libraries)."""
        self.s["launcher_music"] = bool(on)
        try:
            L.music(bool(on), asset("launcher_music.mp3"))
        except Exception as ex:  # noqa: BLE001 - no audio device / not Windows: music just stays off
            L.log.info("launcher music: %s", ex)

    def check_launcher_update(self):
        """[delivery] a newer launcher signed by the owner? Download + verify it now; the next start uses it."""
        s = dict(self.s)

        def job():
            upd = D.check_launcher_update(s, APP_VERSION)
            if upd is None:
                return None
            home = D.launcher_home(L.exe_dir())
            if D.pick_newer_launcher(home, APP_VERSION):
                return upd[0]
            D.download_launcher(s, upd, home)
            return upd[0]
        self.worker.run(job, lambda v: v and self._update_ready(v),
                        lambda ex: L.log.info("launcher update check: %s", ex))

    # ------------------------------------------------------------------ advanced drawer
    def _drawer_rect(self):
        inner = self._inner()
        top = inner.top() + self.bar.height() + 1
        return QRectF(inner.right() - PANEL_W, top, PANEL_W, inner.height() - self.bar.height() - self.footer.height() - 1).toRect()

    def toggle_advanced(self):
        if self.pages.currentWidget() is not self.play_page:
            self.switch_tab("play")
        (self.close_advanced if self.drawer.isVisible() else self.open_advanced)()

    # ------------------------------------------------------------------ SERVER BROWSER
    def switch_tab(self, key):
        self.tabs.set_current(key)
        if key == "browser":
            if self.drawer.isVisible():
                self.close_advanced()
            self.pages.setCurrentWidget(self.browser)
        else:
            self.pages.setCurrentWidget(self.play_page)
        self.update()

    def select_server(self, e):
        """[1.1.9] A row of the list was selected: that server is the one PLAY plays (its own account fields)."""
        if e is None:
            self.login_box.setVisible(False)
            return
        if self.sync_cancel is not None or self.running():
            return
        if SB.pin_key(self.f_server.text().strip() or "", self.s.get("game_port_override", 0)) != e.key:
            self.save(self.f_pw.text() if self.remember.isChecked() else None)      # the previous server's account
            self.browser_connect(e)
        self.login_box.setVisible(True)

    def browser_connect(self, e):
        """CONNECT in the browser: [1.1.8] a new server is trusted quietly (identity.py); only a server whose certificate
        differs from the one remembered for it shows the identity warning first."""
        known = ID.get(ID.key_of(e.host, e.game_port)).get("cert", "") or SB.known_pin(self.s, e)
        if not e.fingerprint or not known or known == e.fingerprint:
            return self._apply_browser_choice(e)

        def done(res):
            if res:
                ID.accept(ID.key_of(e.host, e.game_port), cert=e.fingerprint)
                self._apply_browser_choice(e)
        self.message("Server identity", "This server's identity changed", self.IDENTITY_TEXT, "warn", "Continue", "Cancel", done)

    def _apply_browser_choice(self, e):
        SB.apply_connect(self.s, e)
        self._browser_names = getattr(self, "_browser_names", {})
        self._browser_names[e.key] = e.name
        d = self.drawer
        self.f_server.setText(self.s["server_address"])
        d.game_port.setValue(0)
        d.web_port.setValue(int(self.s["web_port_override"]))
        d.https_port.setValue(int(self.s["https_port_override"]))
        d.tls_pin.setText(self.s["tls_pin"])
        self._pin_key = e.key
        set_error(self.f_server, False)
        self.save()
        self._load_account(e.key)
        self.status_info = None
        self.switch_tab("play")
        self.show_server()
        self._update_hints()
        self.refresh_status(news=True)
        self._update_version()
        self.set_status("%s selected. %s" % (e.name, "Press PLAY." if self.f_user.text() else
                                              "Enter your account for this server (or CREATE ACCOUNT), then PLAY."), "ok")
        (self.f_pw if self.f_user.text() else self.f_user).setFocus()

    def open_advanced(self):
        r = self._drawer_rect()
        self.drawer.setGeometry(r)
        self._update_hints()
        self.drawer.show()
        self.drawer.raise_()
        self.drawer_anim.stop()
        self.drawer_anim.setStartValue(QPoint(r.x() + 40, r.y()))
        self.drawer_anim.setEndValue(r.topLeft())
        self.drawer_anim.start()

    def close_advanced(self):
        self.save()
        self._update_version()
        self.drawer.hide()

    # ------------------------------------------------------------------ close
    def closeEvent(self, e):
        try:
            L.music(False, "")
        except Exception:  # noqa: BLE001
            pass
        try:
            self.save(self.f_pw.text() if self.remember.isChecked() else None)
        finally:
            super().closeEvent(e)


# ==================================================================================================== entry
def make_app(argv=None):
    if os.environ.get("QT_QPA_PLATFORM") == "offscreen" and not os.environ.get("QT_QPA_FONTDIR"):
        os.environ["QT_QPA_FONTDIR"] = os.path.join(os.environ.get("WINDIR", r"C:\Windows"), "Fonts")
    app = QApplication.instance() or QApplication(argv or sys.argv)
    app.setApplicationName(APP_TITLE)
    app.setStyleSheet(stylesheet())
    app.setFont(font(10))
    return app


def dry_launch(out, sync=False):
    """What LOGIN would start (the java command line, its folder, the New UI override, DirectX), without a window, a lobby
    block or a client. Library mode: the play folder of the chosen server - with sync=True after the same first-run install
    (official signed base, packs) and per-server sync the window runs. Returns 0 (startable) / 2 (problems)."""
    s = L.load_settings()
    if L.first_run_defaults(s):
        L.save_settings(s)
    L.setup_logging(s)
    setup = L.run_player_setup(s["install_dir"]) if (L.FROZEN and L.is_install(s["install_dir"])) else []
    a = L.address_from_settings(s)
    req = None
    if sync:
        try:
            req = D.requirement(a.api(timeout=8).status())        # [1.1.7] the client this server needs
        except Exception:  # noqa: BLE001
            req = None
    mode = D.launch_mode(s, a, req=req) if sync else D.mode(s)   # [1.1.6] the same choice as LOGIN (a remote server with data: its folder)
    ui = s.get("install_dir") if D.mode(s) != "library" else None
    lines = ["launcher=%s frozen=%s mode=%s app_dir=%s" % (APP_VERSION, L.FROZEN, mode, L.core.app_dir())]
    eff = s
    if mode == "library":
        last = [0.0]

        def cb(snap):
            if time.time() - last[0] > 5:
                last[0] = time.time()
                L.log.info("dry-launch progress: %s", {k: snap.get(k) for k in ("phase", "files", "files_total", "bytes",
                                                                                 "bytes_total")})
        lib = D.library_dir(s)
        if sync:
            t0 = time.time()
            if not os.path.isfile(os.path.join(lib, "official.json")) and D.first_run_installs(s):
                v = D.install_official(s, cb)
                lines.append("installed official base %s in %.0f s" % (v, time.time() - t0))
            t1 = time.time()
            r = D.sync_server(s, a, cb, req=req)
            lines.append("synced %s in %.0f s: base %s content %s downloaded %d linked %d copied %d left-out %d (client check: %s)" % (
                a.host, time.time() - t1, r["base_version"], r["content_version"] or "none", r["downloaded"], r["linked"],
                r["copied"], r.get("partial", 0), D.compare_client(s, a, req)[0] if req else "no requirement"))
            play = r["play"]
        else:
            st = D.load_json(os.path.join(lib, "servers", D.server_id("%s:%d" % (a.host, a.game_port)), "state.json")) or {}
            play = os.path.join(lib, "servers", D.server_id("%s:%d" % (a.host, a.game_port)), "game") if st else ""
        lines.append("library=%s play=%s" % (lib, play))
        eff = D.play_settings(s, play, ui) if play else dict(s, install_dir="")
    effl, problem = L.launch_settings(eff, int(s.get("character_override", 0)))
    cmd, cwd = L.core.command_from_settings(effl)
    env = L.core.client_env(effl["install_dir"])
    probs = L.launch_problems(eff) if eff.get("install_dir") else ["no play folder yet (run with --sync)"]
    inst = effl["install_dir"]
    present = {rel: os.path.isfile(os.path.join(inst, *rel.split("/"))) for rel in (
        "Build/All/test1048.jar", "Build/All/Bin/client.xml", "data/dfdata.sfai", "jre/bin/java.exe",
        "data/dev/dfdata/xml-files/config/configuration_client_dfhost.xml")} if inst else {}
    with open(out, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
        f.write("command=%s\ncwd=%s\nSFBASE=%s\nserver=%s:%d\napi=%s\nmanifest=%s\npin=%s\noverride=%s\nfiles=%s\n"
                "directx_missing=%s\nproblems=%s\nsetup=%s\n" % (
                    " ".join(cmd), cwd, env.get("SFBASE"), a.host, a.game_port, a.api_base, a.manifest_url,
                    a.tls_pin or "(tofu)", effl.get("override_dir") or "(MISSING)", present,
                    [m["dll"] for m in L.missing_runtimes(inst)], probs, setup))
    return 0 if not probs else 2


def _tidy(exe_folder):
    try:
        D.tidy_launcher_home(exe_folder, APP_VERSION, log=L.log)
    except Exception:  # noqa: BLE001 - tidying never stops the launcher
        L.log.exception("launcher folder tidy failed")


def main():
    try:
        import ctypes
        ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID("DarkfallInfinite.Launcher")
    except Exception:  # noqa: BLE001
        pass
    if "--selftest" in sys.argv:
        # build check for the frozen exe: render the window offscreen into a PNG, no network, no settings written
        # usage: set QT_QPA_PLATFORM=offscreen & DarkfallInfiniteLauncher.exe --selftest C:\path\shot.png
        out = sys.argv[sys.argv.index("--selftest") + 1]
        # (set DARKFALL_LAUNCHER_HOME to a scratch folder: the frozen exe runs its first-run setup like a real start)
        app = make_app()
        s = L.load_settings()
        setup = []
        if L.FROZEN:
            L.first_run_defaults(s)
            setup = L.run_player_setup(s["install_dir"]) if L.is_install(s["install_dir"]) else []
        w = LauncherWindow(s, autostart=False)
        w.show()
        for _ in range(20):
            app.processEvents()
            time.sleep(0.02)
        ok = w.grab().save(out)
        # the Server Browser tab too (table + details widgets in the trimmed Qt), without asking the network
        w.browser.updated = time.time()
        w.browser.timer.stop()
        w.switch_tab("browser")
        w.browser.rebuild()
        for _ in range(10):
            app.processEvents()
            time.sleep(0.02)
        ok = w.grab().save(os.path.splitext(out)[0] + "_browser.png") and ok
        with open(out + ".txt", "w", encoding="utf-8") as f:
            f.write("selftest ok=%s frozen=%s assets=%s modes=%d\ninstall=%s server=%s ui=%s override=%s patch=%s\nsetup=%s\n" % (
                ok, L.FROZEN, asset("hero.png"), w.drawer.window.count(), s.get("install_dir"), s.get("server_address"),
                "New UI (always)", L.resolve_override_dir(s["install_dir"]) if s.get("install_dir") else "(library)",
                L.address_from_settings(s).manifest_url, setup))
        return 0 if ok else 1
    if "--dry-launch" in sys.argv:
        # release check: what LOGIN would start, without starting anything (no window, no lobby block, no client)
        # usage: DarkfallInfiniteLauncher.exe --dry-launch C:\path\launch.txt [--sync]   (runs the first-run setup like a real
        # start; --sync in library mode = install the official files + sync the chosen server's play folder first)
        return dry_launch(sys.argv[sys.argv.index("--dry-launch") + 1], sync="--sync" in sys.argv)
    if L.FROZEN:                                 # [delivery] a newer launcher, downloaded + verified earlier? start that one
        try:
            newer = D.pick_newer_launcher(D.launcher_home(L.exe_dir()), APP_VERSION)
            if newer:
                import subprocess
                subprocess.Popen([newer] + sys.argv[1:], cwd=os.path.dirname(newer))
                return 0
        except Exception:  # noqa: BLE001 - never block the start over an update
            pass
    app = make_app()
    s = L.load_settings()
    if L.first_run_defaults(s):
        L.save_settings(s)
    L.setup_logging(s)
    L.log.info("launcher %s start (frozen=%s) install=%s", APP_VERSION, L.FROZEN, s.get("install_dir"))
    if L.FROZEN:                                 # [1.1.5] game files out of versions\<v>\, older launchers out of versions\
        threading.Thread(target=lambda: _tidy(L.exe_dir()), name="launcher-tidy", daemon=True).start()
    if L.FROZEN:
        try:
            L.run_player_setup(s["install_dir"])
        except Exception:  # noqa: BLE001 - setup problems must not stop the launcher
            L.log.exception("player setup failed")
    w = LauncherWindow(s)
    w.show()
    return app.exec()


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception:
        traceback.print_exc()
        raise
