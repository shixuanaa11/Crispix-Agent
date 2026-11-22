import pytest
from unittest.mock import MagicMock
from src.providers.aliyun import AliyunImageSearchProvider


@pytest.fixture
def provider():
    return AliyunImageSearchProvider(api_key="test-key", workspace_id="ws-123")


def test_name(provider):
    assert provider.name == "aliyun"


def test_extract_results(provider):
    item = MagicMock()
    item.type = "image_search_call"
    item.output = [
        {"title": "Img1", "url": "https://img.example.com/1.jpg"},
    ]
    resp = MagicMock()
    resp.output = [item]

    results, _ = provider._extract_results(resp)
    assert len(results) == 1
    assert results[0].source == "aliyun"
    assert results[0].url == "https://img.example.com/1.jpg"


def test_extract_results_empty_output(provider):
    item = MagicMock()
    item.type = "image_search_call"
    item.output = []
    resp = MagicMock()
    resp.output = [item]

    results, _ = provider._extract_results(resp)
    assert results == []


@pytest.mark.asyncio
async def test_health_check(provider):
    assert await provider.health_check() is True
