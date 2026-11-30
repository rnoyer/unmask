import pytest


@pytest.mark.slow
def test_cuda_available():
    import torch

    assert torch.cuda.is_available()
    assert "3050" in torch.cuda.get_device_name(0)


def test_ultralytics_version():
    import ultralytics

    assert ultralytics.__version__ == "8.4.222"
