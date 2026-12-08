# -*- coding: utf-8 -*-
"""让 pytest 能直接 import app/src/main/python 下的模块。

这些模块（connection / file_browser / network_diagnostics / settings）都不依赖
Chaquopy 或 Android，因此可以在 PC 上直接跑单测。
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
PY_SRC = os.path.join(ROOT, 'app', 'src', 'main', 'python')

if PY_SRC not in sys.path:
    sys.path.insert(0, PY_SRC)
