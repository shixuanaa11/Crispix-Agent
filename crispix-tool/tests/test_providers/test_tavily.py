import pytest
from unittest.mock import MagicMock, patch


@pytest.fixture
def provider():
    with patch("src.providers.tavily.TavilyClient"):
        from src.providers.tavily import TavilyProvider
        p = TavilyProvider(api_key="tvly-test")
        p.client.search = MagicMock(return_value={
            "results": [
                {"title": "R1", "url": "https://t.com/1", "content": "C1", "score": 0.9},
                {"title": "R2", "url": "https://t.com/2", "content": "C2", "score": 0.8},
            ]
        })
        return p


@pytest.mark.asyncio
async def test_search_returns_results(provider):
    results = await provider.search("test query", max_results=2)
    assert len(results) == 2
    assert results[0].title == "R1"
    assert results[0].source == "tavily"
    assert results[0].score == 0.9


@pytest.mark.asyncio
async def test_search_empty(provider):
    provider.client.search = MagicMock(return_value={"results": []})
    results = await provider.search("empty query")
    assert results == []


@pytest.mark.asyncio
async def test_health_check(provider):
    assert await provider.health_check() is True
