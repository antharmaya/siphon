"""Where downloads go: asked once when the app first opens, and from the status bar whenever someone wants another place.

One answer for the whole computer (paths.choose_downloads): the command line and the browser button follow it.
"""

from __future__ import annotations

from pathlib import Path

from PySide6.QtGui import QFont, QIcon
from PySide6.QtWidgets import QButtonGroup, QDialog, QFileDialog, QHBoxLayout, QLabel, QPushButton, QRadioButton, QVBoxLayout

from .. import paths

MARK = Path(__file__).resolve().parents[1] / "web" / "mark.svg"


class FolderDialog(QDialog):
    def __init__(self, parent=None, now: str | None = None):
        super().__init__(parent)
        self.setWindowTitle("siphon")
        self.setMinimumWidth(520)
        home = str(paths.suggested_downloads())
        self.other = now if now and now not in (home, paths.HERE) else None

        lay = QVBoxLayout(self)
        lay.setContentsMargins(32, 28, 32, 24)
        lay.setSpacing(12)
        if MARK.exists():
            mark = QLabel()
            mark.setPixmap(QIcon(str(MARK)).pixmap(52, 52))
            lay.addWidget(mark)
        title = QLabel("Where should downloads go?")
        big = QFont(title.font())
        big.setPointSizeF(big.pointSizeF() * 1.8)
        big.setWeight(QFont.DemiBold)
        title.setFont(big)
        lay.addWidget(title)
        said = QLabel("Asked once. The browser button and the command line follow it, and you can change it at the bottom of the window.")
        said.setWordWrap(True)
        lay.addWidget(said)
        lay.addSpacing(6)

        self.pick = QButtonGroup(self)
        self.usual = QRadioButton(paths.tidy(home))
        self.another = QRadioButton()
        self.pick.addButton(self.usual)
        self.pick.addButton(self.another)
        lay.addWidget(self.usual)
        row = QHBoxLayout()
        row.addWidget(self.another, 1)
        self.browse = QPushButton("Choose…")
        self.browse.clicked.connect(self._browse)
        row.addWidget(self.browse)
        lay.addLayout(row)
        self.problem = QLabel()
        self.problem.setWordWrap(True)
        self.problem.setStyleSheet("color:#d9534f")
        self.problem.hide()
        lay.addWidget(self.problem)
        lay.addSpacing(10)

        end = QHBoxLayout()
        end.addStretch(1)
        self.ok = QPushButton("Save here")
        self.ok.setDefault(True)
        self.ok.clicked.connect(self._keep)
        end.addWidget(self.ok)
        lay.addLayout(end)

        self._show_other()
        (self.another if self.other else self.usual).setChecked(True)
        self.another.toggled.connect(lambda on: self._browse() if on and not self.other else None)

    def _show_other(self) -> None:
        self.another.setText(paths.tidy(self.other) if self.other else "Another folder")

    def _browse(self) -> None:
        start = self.other or str(paths.suggested_downloads().parent)
        d = QFileDialog.getExistingDirectory(self, "Where should downloads go?", start)
        if d:
            self.other = d
            self._show_other()
            self.another.setChecked(True)
        elif not self.other:
            self.usual.setChecked(True)

    def _keep(self) -> None:
        try:
            paths.choose_downloads(self.other if self.another.isChecked() and self.other else paths.suggested_downloads())
        except paths.FolderProblem as e:
            self.problem.setText(str(e))
            self.problem.show()
            return
        self.accept()


def ask_once(parent=None) -> None:
    """The first time only. Closed without an answer, downloads go to the usual folder and it asks again next time."""
    if paths.chosen_downloads() is None:
        FolderDialog(parent).exec()
