import pytest
from unittest.mock import MagicMock, patch, AsyncMock
from src.providers.volcengine import VolcengineProvider
from src.providers.base import SearchResult


@pytest.fixture
def provider():
    return VolcengineProvider(api_key="test-key")


def test_name(provider):
    assert provider.name == "volcengine"


def test_extract_results_with_web_search_call(provider):
    item = MagicMock()
    item.type = "web_search_call"
    item.output = [
        {"title": "T1", "url": "https://a.com", "snippet": "S1"},
        {"title": "T2", "url": "https://b.com", "snippet": "S2"},
    ]
    resp = MagicMock()
    resp.output = [item]

    results = provider._extract_results(resp)
    assert len(results) == 2
    assert results[0].title == "T1"
    assert results[0].url == "https://a.com"
    assert results[0].source == "volcengine"


def test_extract_results_no_web_search_call(provider):
    item = MagicMock()
    item.type = "message"
    item.output = None
    resp = MagicMock()
    resp.output = [item]

    results = provider._extract_results(resp)
    assert results == []


def test_extract_results_json_string_output(provider):
    import json
    item = MagicMock()
    item.type = "web_search_call"
    item.output = json.dumps([{"title": "T", "url": "https://c.com", "snippet": "S"}])
    resp = MagicMock()
    resp.output = [item]

    results = provider._extract_results(resp)
    assert len(results) == 1
    assert results[0].url == "https://c.com"


@pytest.mark.asyncio
async def test_health_check(provider):
    result = await provider.health_check()
    assert result is True