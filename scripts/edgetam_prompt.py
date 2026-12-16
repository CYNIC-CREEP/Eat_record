"""Inputs for the pinned three-slot single-image EdgeTAM decoder."""
import numpy as np


def decoder_inputs(features, box, point=None):
    corners = np.asarray(box, dtype=np.float32).reshape(1, 2, 2)
    extra = np.zeros((1, 1, 2), dtype=np.float32)
    kinds = np.zeros((1, 3, 5), dtype=np.float32)
    kinds[0, 0, 2] = kinds[0, 1, 3] = 1
    if point is None:
        kinds[0, 2, 4] = 1
    else:
        extra[0, 0] = point
        kinds[0, 2, 1] = 1
    return {**features, "points": np.concatenate([corners, extra], axis=1), "point_types": kinds}


def center_point_inputs(features, point):
    coords = np.zeros((1, 3, 2), dtype=np.float32)
    coords[0, 0] = point
    kinds = np.zeros((1, 3, 5), dtype=np.float32)
    kinds[0, 0, 1] = kinds[0, 1, 4] = kinds[0, 2, 4] = 1
    return {**features, "points": coords, "point_types": kinds}
