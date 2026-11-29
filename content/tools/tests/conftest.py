from pathlib import Path

import pytest

ATTRACTIONS_DIR = Path(__file__).resolve().parents[2] / "attractions"


@pytest.fixture
def attractions_dir():
    return ATTRACTIONS_DIR
