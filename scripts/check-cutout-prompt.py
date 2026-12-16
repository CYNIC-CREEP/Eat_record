"""Verify legacy-prompt equivalence and ONNX/MNN conversion on real corpus inputs."""
import argparse
import importlib.util
import json
import pathlib
import sys

sys.dont_write_bytecode = True
ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT / "build/deps/vision/python"), str(ROOT / "build/deps/cutout-eval/python")]
import numpy as np
import onnxruntime as ort
from edgetam_prompt import decoder_inputs

spec = importlib.util.spec_from_file_location("corpus", ROOT / "scripts/evaluate-food-cutout.py")
corpus = importlib.util.module_from_spec(spec)
spec.loader.exec_module(corpus)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--legacy-decoder", type=pathlib.Path, required=True)
    parser.add_argument("--model-dir", type=pathlib.Path, required=True)
    parser.add_argument("--output", type=pathlib.Path, required=True)
    args = parser.parse_args()
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    reference = ort.InferenceSession(str(args.model_dir / "decoder.onnx"), sess_options=options)
    manifest = json.loads((ROOT / "assets/models/model_manifest.json").read_text(encoding="utf-8"))
    reports = []
    for case in ("1859", "1865", "1866"):
        photo, pixels = corpus.imported_image(ROOT / f"tests/food-cutout/images/{case}.jpg")
        sampled = corpus.antialiased_rgb(pixels.astype(np.uint8)).astype(np.float32)
        primary, _ = corpus.evaluation.mnn(ROOT / "build/deps/vision" / manifest["full"]["file"],
                {None: (sampled / max(1, sampled.max()) - .5).transpose(2, 0, 1)[None]})
        mask = primary[manifest["full"]["output_name"]][0, 0]
        mask = (mask-mask.min()) / (mask.max()-mask.min())
        y, x = np.where(mask > .5)
        box = np.array([x.min()*2, y.min()*2, (x.max()+1)*2, (y.max()+1)*2], np.float32).clip(0, 1023).reshape(1, 2, 2)
        encoder_pixels = corpus.evaluation.native_resize(pixels, 1024, 1024)
        data = ((encoder_pixels/255-[.485,.456,.406])/[.229,.224,.225]).transpose(2,0,1)[None]
        features, _ = corpus.evaluation.mnn(ROOT / "build/deps/vision" / manifest["refiner"]["encoder"]["file"], {"image": data})
        legacy, _ = corpus.evaluation.mnn(args.legacy_decoder, {**features, "box": box})
        current, _ = corpus.evaluation.mnn(args.model_dir / "decoder.mnn", decoder_inputs(features, box))
        legacy_iou = []
        for before, after in zip(legacy["masks"][0], current["masks"][0]):
            a, b = before > 0, after > 0
            overlap = float((a & b).sum() / max(1, (a | b).sum()))
            if overlap < .995:
                raise AssertionError(f"Legacy prompt changed for {case}: {overlap}")
            legacy_iou.append(overlap)
        conversion = []
        for point in (None, [float(box[0, :, 0].mean()), float(box[0, :, 1].mean())]):
            inputs = decoder_inputs(features, box, point)
            expected = dict(zip([item.name for item in reference.get_outputs()], reference.run(None, inputs)))
            actual, _ = corpus.evaluation.mnn(args.model_dir / "decoder.mnn", inputs)
            for index, (left, right) in enumerate(zip(expected["masks"][0], actual["masks"][0])):
                a, b = left > 0, right > 0
                overlap = float((a & b).sum() / max(1, (a | b).sum()))
                score = float(expected["scores"][0, index])
                if score >= .7 and overlap < .98:
                    raise AssertionError(f"MNN conversion differs for {case}: {overlap}")
                conversion.append({"guided": point is not None, "index": index, "iou": overlap, "score": score})
        reports.append({"case": case, "legacyPromptIou": legacy_iou, "conversion": conversion})
    args.output.write_text(json.dumps(reports, indent=2), encoding="utf-8")
    print("PASS: legacy prompt equivalence and ONNX/MNN conversion on three source photos")


if __name__ == "__main__":
    main()
