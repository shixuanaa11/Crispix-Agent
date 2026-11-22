import pytest
from unittest.mock import AsyncMock, MagicMock, patch
from src.providers.base import SearchResult


@pytest.fixture
def mock_volcengine_response():
    item = MagicMock()
    item.type = "web_search_call"
    item.output = [
        {"title": "Test Title", "url": "https://example.com", "snippet": "Test snippet"},
    ]
    resp = MagicMock()
    resp.output = [item]
    return resp


@pytest.fixture
def mock_aliyun_response():
    item = MagicMock()
    item.type = "image_search_call"
    item.output = [
        {"title": "Image Title", "url": "https://example.com/img.jpg"},
    ]
    resp = MagicMock()
    resp.output = [item]
    return resp


@pytest.fixture
def mock_firecrawl_response():
    return {
        "metadata": {"title": "Page Title"},
        "markdown": "# Page Content\n\nSome content here.",
    }


@pytest.fixture
def sample_search_results():
    return [
        SearchResult(
            title="Result 1",
            url="https://example.com/1",
            snippet="Snippet 1",
            source="volcengine",
        ),
        SearchResult(
            title="Result 2",
            url="https://example.com/2",
            snippet="Snippet 2",
            source="volcengine",
        ),
    ]
