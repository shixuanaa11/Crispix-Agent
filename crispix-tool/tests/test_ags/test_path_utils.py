"""AGS path_utils 单元测试。"""

import pytest

from src.ags.path_utils import normalize_relative_path, resolve_workspace_path


def test_normalize_relative():
    assert normalize_relative_path("_workspace/events.jsonl") == "_workspace/events.jsonl"


def test_strip_mnt_cos_prefix():
    assert normalize_relative_path("/mnt/cos/foo.md") == "foo.md"


def test_reject_traversal():
    with pytest.raises(ValueError):
        normalize_relative_path("../secret")


def test_resolve_path():
    assert resolve_workspace_path("/mnt/cos", "a/b.txt") == "/mnt/cos/a/b.txt"
