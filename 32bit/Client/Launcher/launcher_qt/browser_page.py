r"""Darkfall Infinite launcher - the SERVER BROWSER tab (PySide6). Logic lives in server_browser.py.

Layout (the window's body area, 1000 x ~550): header (title, counts, ADD BY ADDRESS, REFRESH), a filter row (search,
All / Favourites / Recent, hide full, hide offline, same version), the server table (star, name, region, players, version,
ping; click a header to sort, click the star to favourite) and a details card for the selected server (description, its own
message of the day + news fetched from it with the listed certificate pinned, certificate fingerprint, links, CONNECT).
Every text that comes from the list or from a server is shown as PLAIN text (no HTML), tooltips are escaped.
"""
import html
import time

from PySide6.QtCore import Qt, QRectF, QTimer, QUrl, Signal
from PySide6.QtGui import QBrush, QColor, QDesktopServices, QFont, QPainter, QPen
from PySide6.QtWidgets import (QAbstractItemView, QFrame, QHBoxLayout, QHeaderView, QLabel, QLineEdit, QScrollArea, QSizePolicy,
                               QTreeWidget, QTreeWidgetItem, QVBoxLayout, QWidget)

import launch_logic as L
import server_browser as SB
from widgets import C, AnimButton, DarkDialog, FieldLabel, Segmented, ToggleSwitch, font, label, qc, set_error

COLS = ("", "SERVER", "REGION", "PLAYERS", "VERSION", "PING")


def tip(text):
    """Tooltip text that is never interpreted as HTML from the server (forced rich text, escaped)."""
    return "<qt>%s</qt>" % html.escape(text or "").replace("\n", "<br>")


def plain(text="", role=None, wrap=False):
    l = label("", role, wrap)
    l.setTextFormat(Qt.PlainText)
    l.setText(text)
    return l


# ==================================================================================================== title bar tabs
class TabStrip(QWidget):
    """PLAY | SERVER BROWSER in the title bar; the active tab gets white text and an accent underline."""
    changed = Signal(str)

    def __init__(self, tabs, parent=None):
        super().__init__(parent)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(2)
        self.buttons = {}
        for key, text in tabs:
            b = _TabButton(text)
            b.clicked.connect(lambda _=False, k=key: self.set_current(k, emit=True))
            self.buttons[key] = b
            lay.addWidget(b)
        self.current = tabs[0][0]
        self.buttons[self.current].active = True

    def set_current(self, key, emit=False):
        if key not in self.buttons:
            return
        changed = key != self.current
        self.current = key
        for k, b in self.buttons.items():
            b.active = k == key
            b.update()
        if emit and changed:
            self.changed.emit(key)


class _TabButton(AnimButton):
    def __init__(self, text):
        super().__init__(text, "titlebar", height=40, font_size=8.3, spacing=1.6, radius=0)
        self.active = False
        self.setFixedWidth(self.fontMetrics().horizontalAdvance(text) + 46)

    def paintEvent(self, _e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        if self._hover > 0.01 and not self.active:
            p.fillRect(self.rect(), QColor(255, 255, 255, int(14 * self._hover)))
        p.setFont(self.font())
        p.setPen(qc("#ffffff") if self.active else qc("text_dim") if self._hover > 0.5 else qc("text_muted"))
        p.drawText(QRectF(self.rect()), Qt.AlignCenter, self.text())
        if self.active:
            p.setPen(Qt.NoPen)
            p.setBrush(qc("accent"))
            p.drawRoundedRect(QRectF(14, self.height() - 3, self.width() - 28, 3), 1.5, 1.5)
        p.end()


# ==================================================================================================== table
class _Item(QTreeWidgetItem):
    """Sorts by the value in UserRole (numbers as numbers)."""

    def __lt__(self, other):
        col = self.treeWidget().sortColumn() if self.treeWidget() else 1
        a, b = self.data(col, Qt.UserRole), other.data(col, Qt.UserRole)
        try:
            return a < b
        except TypeError:
            return str(a) < str(b)


TREE_QSS = """
QTreeWidget { background: rgba(14,17,22,210); border: 1px solid %(card_border)s; border-radius: 8px; outline: 0;
              alternate-background-color: rgba(255,255,255,6); color: %(text)s; font-size: 9.5pt; }
QTreeWidget::item { height: 32px; border: none; padding-left: 4px; }
QTreeWidget::item:hover { background: rgba(59,130,246,0.10); }
QTreeWidget::item:selected { background: #1c2a42; color: %(text)s; }
QHeaderView { background: transparent; }
QHeaderView::section { background: #1a1d22; color: %(text_muted)s; font-size: 7.5pt; font-weight: 700; letter-spacing: 1px;
                       border: none; border-bottom: 1px solid %(card_border)s; padding: 7px 6px; }
QHeaderView::section:first { border-top-left-radius: 8px; }
QHeaderView::section:last { border-top-right-radius: 8px; }
QHeaderView::down-arrow, QHeaderView::up-arrow { width: 0; height: 0; }
""" % C


class Card(QFrame):
    def paintEvent(self, _e):
        p = QPainter(self)
        p.setRenderHint(QPainter.Antialiasing)
        p.setPen(QPen(QColor(255, 255, 255, 22), 1))
        p.setBrush(QColor(14, 17, 22, 215))
        p.drawRoundedRect(QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5), 9, 9)
        p.end()


# ==================================================================================================== add-by-address dialog
class AddServerDialog(DarkDialog):
    """Address (+ optional name) -> a favourite. on_add(address, name) returns '' or an error text."""

    def __init__(self, parent, on_add):
        super().__init__(parent, "Add server", 400)
        self.on_add = on_add
        intro = plain("Add a server that is not on the public list (a friend's or a private server). It is kept in your "
                      "favorites. Its certificate is trusted the first time you connect.", "dim", True)
        intro.setStyleSheet("color: %s; font-size: 9.5pt;" % C["text_dim"])
        self.body_lay.addWidget(intro)
        self.body_lay.addSpacing(4)
        self.body_lay.addWidget(FieldLabel("Server address"))
        self.f_addr = QLineEdit()
        self.f_addr.setPlaceholderText("play.example.org or 203.0.113.5:21000")
        self.body_lay.addWidget(self.f_addr)
        self.err = label("", "error")
        self.err.hide()
        self.body_lay.addWidget(self.err)
        self.body_lay.addWidget(FieldLabel("Name (optional)"))
        self.f_name = QLineEdit()
        self.f_name.setPlaceholderText("how it shows in your list")
        self.body_lay.addWidget(self.f_name)
        self.body_lay.addSpacing(8)
        row = QHBoxLayout()
        cancel = AnimButton("CANCEL", "secondary", height=40)
        cancel.clicked.connect(self.reject)
        self.btn_add = AnimButton("ADD SERVER", "primary", height=40)
        self.btn_add.clicked.connect(self.submit)
        row.addWidget(cancel, 1)
        row.addWidget(self.btn_add, 2)
        self.body_lay.addLayout(row)
        for e in (self.f_addr, self.f_name):
            e.returnPressed.connect(self.submit)
        self.f_addr.textEdited.connect(lambda _t: (set_error(self.f_addr, False), self.err.hide(), self.adjustSize()))

    def submit(self):
        msg = self.on_add(self.f_addr.text().strip(), self.f_name.text().strip())
        set_error(self.f_addr, bool(msg))
        self.err.setText(msg)
        self.err.setVisible(bool(msg))
        self.adjustSize()
        if not msg:
            self.accept()


# ==================================================================================================== the page
class BrowserPage(QWidget):
    """The Server Browser tab. host = the LauncherWindow (worker, settings, save, set_status, browser_connect)."""

    def __init__(self, host):
        super().__init__()
        self.host = host
        self.entries = []               # [ServerEntry] from the master + favourites not on it
        self.by_key = {}
        self.pings = {}                 # key -> ms | None
        self.direct = {}                # key -> status dict for favourites that are not listed
        self.details = {}               # key -> fetch_details() result
        self.list_error = ""
        self.updated = None
        self.loading = False
        self.selected_key = None
        self._gen = 0                   # refresh generation (late answers of an older refresh are ignored)
        self._build()
        self.timer = QTimer(self)
        self.timer.setInterval(SB.AUTO_REFRESH_S * 1000)
        self.timer.timeout.connect(self.refresh)

    # ------------------------------------------------------------------ layout
    def _build(self):
        s = self.host.s
        root = QVBoxLayout(self)
        root.setContentsMargins(24, 16, 24, 14)
        root.setSpacing(10)
        head = QHBoxLayout()
        head.setSpacing(10)
        title = label("Server Browser", "h1")
        head.addWidget(title)
        head.addSpacing(6)
        self.count = plain("", "hint")
        head.addWidget(self.count, 0, Qt.AlignBottom)
        head.addStretch(1)
        self.btn_add = AnimButton("ADD SERVER", "secondary", height=34, font_size=8.5, spacing=1.0)
        self.btn_add.setToolTip("Add a server that is not on the list, by its address (it lands in Recent)")
        self.btn_add.setFixedWidth(150)
        self.btn_add.clicked.connect(self.on_add)
        head.addWidget(self.btn_add)
        self.btn_refresh = AnimButton("REFRESH", "secondary", height=34, font_size=8.5, spacing=1.0)
        self.btn_refresh.setFixedWidth(118)
        self.btn_refresh.clicked.connect(self.refresh)
        for b in (self.btn_add, self.btn_refresh):
            b.setFocusPolicy(Qt.NoFocus)
        head.addWidget(self.btn_refresh)
        root.addLayout(head)

        filters = QHBoxLayout()
        filters.setSpacing(12)
        self.search = QLineEdit()
        self.search.setProperty("compact", "true")
        self.search.setPlaceholderText("Search servers ...")
        self.search.setClearButtonEnabled(True)
        self.search.setText(s.get("browser_search", ""))
        self.search.setFixedWidth(206)
        self.search.textChanged.connect(lambda _t: self._filters_changed())
        filters.addWidget(self.search)
        self.view = Segmented([("all", "All servers"), ("fav", "Favorites"), ("recent", "Recently played")])
        self.view.setFixedWidth(340)
        self.view.set_value(s.get("browser_view") or "all")
        self.view.changed.connect(lambda _k: self._filters_changed())
        filters.addWidget(self.view)
        self.hide_full = ToggleSwitch("Hide full")
        self.hide_offline = ToggleSwitch("Hide offline")
        self.same_version = ToggleSwitch("My version")
        self.same_version.setToolTip("Only servers running the same game version as your installed files")
        for t, k in ((self.hide_full, "browser_hide_full"), (self.hide_offline, "browser_hide_offline"),
                     (self.same_version, "browser_same_version")):
            t.setChecked(bool(s.get(k)) and t is not self.same_version)
            t.toggled.connect(lambda _b: self._filters_changed())
            if t is self.same_version:             # [1.1.9] PLAY brings every server's own version: no "My version" filter
                t.setVisible(False)
            else:
                filters.addWidget(t)
        filters.addStretch(1)
        root.addLayout(filters)

        main = QHBoxLayout()
        main.setSpacing(14)
        self.tree = QTreeWidget()
        self.tree.setColumnCount(len(COLS))
        self.tree.setHeaderLabels(list(COLS))
        self.tree.setRootIsDecorated(False)
        self.tree.setIndentation(0)
        self.tree.setUniformRowHeights(True)
        self.tree.setAlternatingRowColors(True)
        self.tree.setSelectionMode(QAbstractItemView.SingleSelection)
        self.tree.setSortingEnabled(True)
        self.tree.setStyleSheet(TREE_QSS)
        self.tree.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.tree.setFocusPolicy(Qt.NoFocus)
        h = self.tree.header()
        h.setStretchLastSection(False)
        h.setSectionResizeMode(1, QHeaderView.Stretch)
        for col, w in ((0, 34), (2, 104), (3, 84), (4, 128), (5, 66)):
            h.setSectionResizeMode(col, QHeaderView.Fixed)
            self.tree.setColumnWidth(col, w)
        h.setSortIndicator(3, Qt.DescendingOrder)
        self.tree.itemSelectionChanged.connect(self._selection_changed)
        self.tree.itemClicked.connect(self._item_clicked)
        self.tree.itemDoubleClicked.connect(lambda it, _c: self.on_connect())
        main.addWidget(self.tree, 1)
        # empty / error overlay on the table
        self.empty = plain("", "hint", True)
        self.empty.setParent(self.tree.viewport())
        self.empty.setAlignment(Qt.AlignCenter)
        self.empty.setStyleSheet("color: %s; font-size: 9.5pt; padding: 20px;" % C["text_dim"])

        self.card = Card()
        self.card.setFixedWidth(300)
        cl = QVBoxLayout(self.card)
        cl.setContentsMargins(18, 16, 18, 16)
        cl.setSpacing(6)
        self.d_name = plain("", "h2", True)
        self.d_name.setStyleSheet("color: %s; font-size: 12.5pt; font-weight: 600;" % C["text"])
        cl.addWidget(self.d_name)
        self.d_sub = plain("", "hint", True)
        cl.addWidget(self.d_sub)
        self.d_badges = plain("", None, False)
        self.d_badges.setStyleSheet("color: %s; font-size: 9pt; font-weight: 600;" % C["text_accent"])
        cl.addWidget(self.d_badges)
        sc = QScrollArea()
        sc.setWidgetResizable(True)
        sc.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        inner = QWidget()
        il = QVBoxLayout(inner)
        il.setContentsMargins(0, 4, 6, 0)
        il.setSpacing(5)
        self.d_desc = plain("", "dim", True)
        self.d_desc.setStyleSheet("color: %s; font-size: 9.5pt;" % C["text_dim"])
        il.addWidget(self.d_desc)
        self.l_motd = FieldLabel("Message of the day")
        il.addSpacing(4)
        il.addWidget(self.l_motd)
        self.d_motd = plain("", None, True)
        self.d_motd.setStyleSheet("color: %s; font-size: 9.5pt;" % C["text_warm"])
        il.addWidget(self.d_motd)
        self.l_news = FieldLabel("News")
        il.addSpacing(4)
        il.addWidget(self.l_news)
        self.d_news = plain("", None, True)
        self.d_news.setStyleSheet("color: %s; font-size: 9pt;" % C["text_dim"])
        il.addWidget(self.d_news)
        il.addSpacing(4)
        self.l_fp = FieldLabel("Server certificate (SHA-256)")
        il.addWidget(self.l_fp)
        self.d_fp = plain("", None, True)
        self.d_fp.setStyleSheet("color: %s; font-family: Consolas; font-size: 8.3pt;" % C["text_muted"])
        self.d_fp.setTextInteractionFlags(Qt.TextSelectableByMouse)
        il.addWidget(self.d_fp)
        il.addStretch(1)
        sc.setWidget(inner)
        cl.addWidget(sc, 1)
        links = QHBoxLayout()
        links.setSpacing(6)
        self.btn_web = AnimButton("WEBSITE", "ghost", height=28, font_size=8.3, spacing=1.0, radius=5)
        self.btn_web.clicked.connect(lambda: self._open_link("website"))
        self.btn_discord = AnimButton("DISCORD", "ghost", height=28, font_size=8.3, spacing=1.0, radius=5)
        self.btn_discord.clicked.connect(lambda: self._open_link("discord"))
        links.addWidget(self.btn_web)
        links.addWidget(self.btn_discord)
        links.addStretch(1)
        cl.addLayout(links)
        row = QHBoxLayout()
        row.setSpacing(8)
        self.btn_fav = AnimButton("☆  FAVORITE", "secondary", height=40, font_size=8.5, spacing=0.8)
        self.btn_fav.clicked.connect(self.on_favourite)
        self.btn_connect = AnimButton("SELECT", "primary", height=40, font_size=10, spacing=2.4)
        self.btn_connect.setToolTip("Make this the server of the PLAY page")
        self.btn_connect.clicked.connect(self.on_connect)
        row.addWidget(self.btn_fav, 2)
        row.addWidget(self.btn_connect, 3)
        cl.addLayout(row)
        main.addWidget(self.card)
        root.addLayout(main, 1)

        self.source = plain("", "hint")
        root.addWidget(self.source)
        self._show_details(None)

    def resizeEvent(self, e):
        super().resizeEvent(e)
        self._place_empty()

    def _place_empty(self):
        vp = self.tree.viewport()
        self.empty.setGeometry(0, 0, vp.width(), max(80, vp.height() - 20))

    def paintEvent(self, _e):
        p = QPainter(self)
        p.fillRect(self.rect(), QColor(18, 21, 26, 238))
        p.end()

    def showEvent(self, e):
        super().showEvent(e)
        if self.host.s.get("browser_autorefresh", True):
            self.timer.start()
        if self.updated is None or time.time() - self.updated > SB.AUTO_REFRESH_S:
            QTimer.singleShot(0, self.refresh)

    def hideEvent(self, e):
        super().hideEvent(e)
        self.timer.stop()

    # ------------------------------------------------------------------ data
    def master(self):
        s = self.host.s
        if s.get("master_pin", "").upper() in SB.RETIRED_MASTER_PINS:
            s["master_pin"] = SB.DEFAULT_MASTER_PIN
        return (s.get("master_url") or SB.DEFAULT_MASTER_URL), s.get("master_pin", "")

    def refresh(self):
        if self.loading:
            return
        url, pin = self.master()
        self.loading = True
        self._gen += 1
        gen = self._gen
        if url == "none":                                  # (no master list: favourites / recent / added servers only)
            self.btn_refresh.set_busy(True, "LOADING")
            QTimer.singleShot(0, lambda: self._list_done(gen, [], ""))
            return
        self.btn_refresh.set_busy(True, "LOADING")
        self.btn_refresh.setEnabled(False)
        self.source.setText("Server list: %s  ·  refreshing ..." % url.rstrip("/"))
        self.host.worker.run(lambda: SB.fetch_list(url, pin), lambda r: self._list_done(gen, r, ""),
                             lambda ex: self._list_done(gen, [], str(ex)))

    def _list_done(self, gen, listed, error):
        if gen != self._gen:
            return
        self.loading = False
        self.btn_refresh.set_busy(False, "REFRESH")
        self.btn_refresh.setEnabled(True)
        self.list_error = error
        self.updated = time.time()
        s = self.host.s
        keys = {e.key for e in listed}
        extra = []
        for f in list(s.get("browser_favourites") or []) + list(s.get("browser_recent") or []):
            if isinstance(f, dict) and f.get("key") not in keys:
                e = SB.ServerEntry.from_record(f, s.get("server_pins") or {})
                if e is not None and e.key not in keys:
                    keys.add(e.key)
                    extra.append(e)
        self.entries = listed + extra
        self.by_key = {e.key: e for e in self.entries}
        self.rebuild()
        url = self.master()[0].rstrip("/")
        self.source.setText(("Server list: %s  ·  " % url) + ("could not be loaded" if error else
                            "updated %s" % time.strftime("%H:%M:%S")) + ("  ·  auto-refresh every %d s" % SB.AUTO_REFRESH_S
                                                                       if self.timer.isActive() else ""))
        if error:
            self.host.set_status(error, "warn")
        entries = list(self.entries)
        self.host.worker.run(lambda: SB.ping_all(entries), lambda r: self._pings_done(gen, r))
        for e in extra:                      # favourites that are not on the list: ask them directly
            self.host.worker.run(lambda e=e: SB.fetch_details(e), lambda r, e=e: self._direct_done(gen, e, r))
        if self.selected_key in self.by_key:
            self._load_details(self.by_key[self.selected_key])

    def _pings_done(self, gen, pings):
        if gen != self._gen:
            return
        self.pings.update(pings)
        self.rebuild()

    def _direct_done(self, gen, e, r):
        if gen != self._gen:
            return
        st = r.get("status")
        if st:
            e.name = e.name if e.name != e.host else (SB.clean(st.get("name"), 40) or e.name)
            e.online, e.version = int(st.get("online") or 0), SB.clean(st.get("version"), 48)
            e.frontend = "down" if st.get("frontend") == "down" else "up"
            cl = st.get("client")                        # [1.2] the server's own word on its client beats the list's
            e.client = "x64" if isinstance(cl, dict) and cl.get("type") == "x64" else e.client
        else:
            self.pings[e.key] = None
        self.details[e.key] = r
        self.rebuild()
        if e.key == self.selected_key:
            self._show_details(e)

    # ------------------------------------------------------------------ table
    def visible_entries(self):
        s = self.host.s
        return SB.filter_entries(self.entries, self.search.text(), self.view.value() or "all", self.hide_full.isChecked(),
                                 self.hide_offline.isChecked(), self.same_version.isChecked(), L.installed_version(s),
                                 SB.favourite_keys(s), SB.recent_keys(s), self.pings)

    def rebuild(self):
        s = self.host.s
        favs = set(SB.favourite_keys(s))
        installed = L.installed_version(s)
        rows = self.visible_entries()
        keep = self.selected_key
        recent_view = (self.view.value() or "all") == "recent"
        self.tree.headerItem().setText(2, "LAST PLAYED" if recent_view else "REGION")
        self.tree.setColumnWidth(2, 150 if recent_view else 104)
        if recent_view:                       # newest first; the header click sorting stays for the other views
            order_keys = SB.recent_keys(s)
            rows.sort(key=lambda e: order_keys.index(e.key) if e.key in order_keys else 999)
        col, order = self.tree.sortColumn(), self.tree.header().sortIndicatorOrder()
        self.tree.blockSignals(True)
        self.tree.setSortingEnabled(False)
        self.tree.clear()
        sel_item = None
        for e in rows:
            it = _Item()
            fav = e.key in favs
            it.setText(0, "★" if fav else "☆")
            it.setData(0, Qt.UserRole, 0 if fav else 1)
            it.setForeground(0, QBrush(qc("warn") if fav else qc("text_muted")))
            it.setTextAlignment(0, Qt.AlignCenter)
            it.setText(1, e.name)
            it.setData(1, Qt.UserRole, e.name.lower())
            rr = SB.recent_record(s, e.key) if recent_view else None
            if rr is not None:
                it.setText(2, SB.ago(rr.get("time")) + (("  ·  " + SB.clean(rr.get("account"), 16)) if rr.get("account") else ""))
                it.setData(2, Qt.UserRole, -int(rr.get("time") or 0))
            else:
                it.setText(2, e.region or ("unlisted" if not e.listed else "-"))
                it.setData(2, Qt.UserRole, e.region.lower())
            if e.online < 0:
                players, pkey = "?", -1
            else:
                players = "%d / %d" % (e.online, e.max_players) if e.max_players else "%d" % e.online
                pkey = e.online
            it.setText(3, players)
            it.setData(3, Qt.UserRole, pkey)
            it.setText(4, e.version or "-")
            it.setData(4, Qt.UserRole, e.version)
            ms = self.pings.get(e.key, "wait")
            down = ms is None or e.frontend == "down"
            if ms == "wait":
                it.setText(5, "...")
                it.setData(5, Qt.UserRole, 99998)
            elif ms is None:
                it.setText(5, "offline")
                it.setData(5, Qt.UserRole, 99999)
                it.setForeground(5, QBrush(qc("danger")))
            else:
                it.setText(5, "%d ms" % ms)
                it.setData(5, Qt.UserRole, ms)
                it.setForeground(5, QBrush(qc("ok") if ms < 80 else qc("warn") if ms < 160 else qc("danger")))
            it.setTextAlignment(3, Qt.AlignCenter)
            it.setTextAlignment(5, Qt.AlignRight | Qt.AlignVCenter)
            if installed and installed != "unpatched" and e.version and e.version != installed:
                it.setForeground(4, QBrush(qc("warn")))
                it.setToolTip(4, tip("This server runs %s; your game files are %s." % (e.version, installed)))
            if e.full:
                it.setForeground(3, QBrush(qc("warn")))
                it.setToolTip(3, tip("Full"))
            if down:
                for c in (1, 2, 3, 4):
                    it.setForeground(c, QBrush(qc("text_muted")))
                if e.frontend == "down":
                    it.setToolTip(1, tip("The game server is down (its web gate answers)."))
            if not e.listed:
                it.setToolTip(1, tip("Not on the public list right now (added by address, private, or offline)"))
            it.setData(1, Qt.UserRole + 1, e.key)
            it.setSizeHint(1, it.sizeHint(1))
            self.tree.addTopLevelItem(it)
            if e.key == keep:
                sel_item = it
        self.tree.setSortingEnabled(not recent_view)
        if not recent_view:
            self.tree.sortItems(col, order)
        if sel_item is not None:
            sel_item.setSelected(True)
            self.tree.setCurrentItem(sel_item)
        self.tree.blockSignals(False)
        players = sum(max(0, e.online) for e in rows)       # [1.1.9] what the list shows (listed + added + recent)
        self.count.setText("%d server%s  ·  %d player%s online" % (
            len(rows), "" if len(rows) == 1 else "s", players, "" if players == 1 else "s"))
        if rows:
            self.empty.hide()
        else:
            if self.list_error:
                msg = ("The server list could not be loaded.\n\nPress ADD SERVER to play on a server by its address,"
                       "\nor REFRESH to try the list again.")
            elif self.loading or self.updated is None:
                msg = "Loading the server list ..."
            elif self.entries:
                msg = "No server matches these filters."
            else:
                msg = "No servers yet.\n\nPress ADD SERVER to add one by its address."
            self.empty.setText(msg)
            self._place_empty()
            self.empty.show()
        if keep and keep not in {e.key for e in rows}:
            self.selected_key = None
            self._show_details(None)
        elif keep:
            self._show_details(self.by_key.get(keep))

    def _filters_changed(self):
        s = self.host.s
        s["browser_search"] = self.search.text()[:100]
        s["browser_view"] = self.view.value() or "all"
        s["browser_hide_full"] = self.hide_full.isChecked()
        s["browser_hide_offline"] = self.hide_offline.isChecked()
        s["browser_same_version"] = self.same_version.isChecked()
        self.rebuild()

    def _item_key(self, it):
        return it.data(1, Qt.UserRole + 1) if it is not None else None

    def _item_clicked(self, it, col):
        if col == 0:
            e = self.by_key.get(self._item_key(it))
            if e is not None:
                self.toggle_favourite(e)

    def _selection_changed(self):
        items = self.tree.selectedItems()
        key = self._item_key(items[0]) if items else None
        if key == self.selected_key:
            return
        self.selected_key = key
        e = self.by_key.get(key)
        self._show_details(e)
        if e is not None:
            self._load_details(e)

    def select(self, key):
        """Select a row by key (tests, and after an add)."""
        for i in range(self.tree.topLevelItemCount()):
            it = self.tree.topLevelItem(i)
            if self._item_key(it) == key:
                self.tree.setCurrentItem(it)
                it.setSelected(True)
                return True
        return False

    # ------------------------------------------------------------------ details
    def _load_details(self, e):
        if not e.listed and e.key in self.details:
            return                                         # the favourite's own status is already there
        gen = self._gen
        self.host.worker.run(lambda: SB.fetch_details(e), lambda r: self._details_done(gen, e, r))

    def _details_done(self, gen, e, r):
        self.details[e.key] = r
        if e.key == self.selected_key:
            self._show_details(e)

    def _show_details(self, e):
        on = e is not None
        for w in (self.d_sub, self.d_badges, self.d_desc, self.l_motd, self.d_motd, self.l_news, self.d_news,
                  self.btn_fav, self.btn_connect):
            w.setVisible(on)
        for w in (self.l_fp, self.d_fp):              # [1.1.8] no certificate details shown (trusted quietly on first use)
            w.setVisible(False)
        self.btn_web.setVisible(on and bool(e.website))
        self.btn_discord.setVisible(on and bool(e.discord))
        if not on:
            self.d_name.setText("Select a server")
            self.d_name.setStyleSheet("color: %s; font-size: 12.5pt; font-weight: 600;" % C["text_muted"])
            return
        self.d_name.setStyleSheet("color: %s; font-size: 12.5pt; font-weight: 600;" % C["text"])
        self.d_name.setText(e.name)
        sub = [e.address]
        if e.region:
            sub.append(e.region)
        if e.version:
            sub.append(e.version)
        self.d_sub.setText("  ·  ".join(sub))
        ms = self.pings.get(e.key, "wait")
        ping = "pinging ..." if ms == "wait" else ("no answer" if ms is None else "%d ms" % ms)
        if e.online < 0:
            pl = "players ?"
        else:
            pl = ("%d / %d players" % (e.online, e.max_players)) if e.max_players else "%d players" % e.online
        state = "GAME SERVER DOWN" if e.frontend == "down" else ("FULL" if e.full else "")
        st0 = (self.details.get(e.key) or {}).get("status") or {}
        mode = SB.clean(st0.get("mode"), 24) or ""                      # [1.1.9] MMO / Arena / ... from the server itself
        cl = st0.get("client") if isinstance(st0.get("client"), dict) else {}
        bits = "64-BIT" if (cl.get("type") == "x64" or getattr(e, "client", "x86") == "x64") else ""     # [1.2]
        self.d_badges.setText("  ·  ".join(x for x in (mode.upper(), bits, pl, ping, state) if x))
        self.d_badges.setStyleSheet("color: %s; font-size: 9pt; font-weight: 600;" %
                                    (C["warn"] if state else C["text_accent"]))
        desc = e.description or ("Not on the public list right now (added by address, private, or offline)." if not e.listed
                                 else "No description.")
        rr = SB.recent_record(self.host.s, e.key)
        if rr is not None:
            desc += "\n\nLast played %s%s." % (SB.ago(rr.get("time")), (" as " + SB.clean(rr.get("account"), 16)) if rr.get("account") else "")
        self.d_desc.setText(desc)
        d = self.details.get(e.key)
        if d is None:
            self.d_motd.setText("Asking the server ...")
            self.d_news.setText("")
        elif d.get("error"):
            self.d_motd.setText("The server does not answer right now.")
            self.d_news.setText("")
        else:
            st = d.get("status") or {}
            self.d_motd.setText(SB.clean(st.get("motd"), 300) or "-")
            news = d.get("news") or []
            self.d_news.setText("\n\n".join("%s  %s\n%s" % (SB.clean(n.get("date"), 12), SB.clean(n.get("title"), 80),
                                                            SB.clean(n.get("body"), 300)) for n in news) or "No news.")
        fp = e.fingerprint
        self.d_fp.setText(SB.group_fp(fp) if fp else "not known yet - trusted on first connect")
        known = SB.known_pin(self.host.s, e)
        self.l_fp.setText(("Server certificate (SHA-256)" + ("  ·  trusted" if known and known == fp else "")).upper())
        fav = e.key in SB.favourite_keys(self.host.s)
        self.btn_fav.setText("★  FAVORITE" if fav else "☆  FAVORITE")

    def _open_link(self, which):
        e = self.by_key.get(self.selected_key)
        url = getattr(e, which, "") if e else ""
        if url.startswith(("https://", "http://")):
            QDesktopServices.openUrl(QUrl(url, QUrl.StrictMode))

    # ------------------------------------------------------------------ actions
    def selected(self):
        return self.by_key.get(self.selected_key)

    def toggle_favourite(self, e):
        now = SB.toggle_favourite(self.host.s, e)
        self.host.save()
        self.host.set_status("%s %s favorites." % (e.name, "added to" if now else "removed from"), "info")
        if not now and not e.listed and e.key not in SB.recent_keys(self.host.s):   # an address-only favourite leaves the list
            self.entries = [x for x in self.entries if x.key != e.key]
            self.by_key.pop(e.key, None)
        self.rebuild()

    def on_favourite(self):
        e = self.selected()
        if e is not None:
            self.toggle_favourite(e)

    def on_connect(self):
        e = self.selected()
        if e is not None:
            self.host.browser_connect(e)

    def on_add(self):
        def add(addr, name):
            try:
                e = SB.add_recent_address(self.host.s, addr, name)        # [1.1.9] lands in Recent (star it for Favorites)
            except ValueError as ex:
                return str(ex)
            self.host.save()
            if e.key not in self.by_key:
                e.online = -1
                self.entries.append(e)
                self.by_key[e.key] = e
                gen = self._gen
                self.host.worker.run(lambda: SB.fetch_details(e), lambda r: self._direct_done(gen, e, r))
                self.host.worker.run(lambda: SB.ping_all([e]), lambda r: self._pings_done(gen, r))
            self.view.set_value("recent")
            self.rebuild()
            self.select(e.key)
            self.host.set_status("%s added (Recent). SELECT it to play there; star it to keep it in Favorites." % e.address, "ok")
            return ""
        self.host.show_dialog(AddServerDialog(self.host, add))
