"""Run the packaged MNN models on the local food corpus, with desktop diagnostics."""
import argparse
import hashlib
import importlib.util
import io
import json
import pathlib
import subprocess
import sys
import time

sys.dont_write_bytecode = True
ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT / "build/deps/vision/python"), str(ROOT / "build/deps/cutout-eval/python")]
import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageOps
from edgetam_prompt import center_point_inputs, decoder_inputs

spec = importlib.util.spec_from_file_location("focused_eval", ROOT / "scripts/evaluate-focused-cutout.py")
evaluation = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evaluation)


def antialiased_rgb(pixels, side=512):
    """Use the production triangle filter and its two RGB8 rounding passes."""
    height, width = pixels.shape[:2]
    horizontal = np.empty((height, side, 3), dtype=np.uint8)
    result = np.empty((side, side, 3), dtype=np.uint8)
    for source_size, target, source, axis in (
            (width, horizontal, pixels, 1), (height, result, horizontal, 0)):
        scale = source_size / side
        support = max(1.0, scale)
        for at in range(side):
            center = (at + .5) * scale
            start = max(0, int(center - support + .5))
            end = min(source_size, int(center + support + .5))
            weights = np.maximum(0, 1 - np.abs((np.arange(start, end) - center + .5) / support))
            weights = np.floor(weights / weights.sum() * (1 << 22) + .5).astype(np.int64)
            if axis == 1:
                value = (source[:, start:end].astype(np.int64) * weights[None, :, None]).sum(axis=1)
                target[:, at] = np.clip((value + (1 << 21)) >> 22, 0, 255)
            else:
                value = (source[start:end].astype(np.int64) * weights[:, None, None]).sum(axis=0)
                target[at] = np.clip((value + (1 << 21)) >> 22, 0, 255)
    return result


def largest_component(mask):
    count, labels, stats, _ = cv2.connectedComponentsWithStats(mask.astype(np.uint8), connectivity=4)
    if count < 2:
        return np.zeros(mask.shape, dtype=bool)
    return labels == (1 + np.argmax(stats[1:, cv2.CC_STAT_AREA]))


def focused_mask(old, candidate, light, score):
    core = largest_component(old > .9)
    strong = int((old > .9).sum())
    foreground = int((old > .5).sum())
    count = int(core.sum())
    if count < old.size // 50 or count < strong * .98 or not count * 1.55 <= foreground <= count * 3:
        return None
    outline = largest_component(old > .8)
    y, x = np.where(outline)
    if not x.size or (outline & core).sum() < count * .995 or count < ((x.max()-x.min()+1)*(y.max()-y.min()+1))*.5:
        return None
    raw = candidate > .5
    if score < .85 or not raw.any() or (raw & (old > .5)).sum() < raw.sum()*.9 or (raw & core).sum() < count*.2:
        return None
    combined = np.maximum(candidate, np.where(core, old, 0))
    combined = np.maximum(combined, np.where(light & (old > .65), old, 0))
    components, labels = cv2.connectedComponents((combined > .5).astype(np.uint8), connectivity=4)
    kept = np.zeros(old.shape, dtype=bool)
    for label in range(1, components):
        region = labels == label
        if (region & core).sum() >= 16:
            kept |= region
    area = kept.sum()
    if not count*1.03 <= area <= count*1.45 or (kept & (old > .9)).sum() < strong*.995:
        return None
    near = cv2.dilate(kept.astype(np.uint8), np.ones((3, 3), np.uint8)).astype(bool)
    return np.where(near, combined, 0)


def imported_image(path, preserve_original=False):
    with Image.open(path) as source:
        longest = max(source.size)
        sample = 1
        while (longest / (2 * sample) >= 2048 if preserve_original else longest / sample > 2048):
            sample *= 2
        source.draft("RGB", (source.width // sample, source.height // sample))
        photo = ImageOps.exif_transpose(source).convert("RGB")
    if preserve_original:
        photo.thumbnail((2048, 2048), Image.Resampling.BILINEAR)
    else:
        photo.thumbnail((1600, 1600), Image.Resampling.BILINEAR)
        encoded = io.BytesIO()
        photo.save(encoded, format="JPEG", quality=92)
        encoded.seek(0)
        photo = Image.open(encoded).convert("RGB")
    ratio = min(1, 1024 / max(photo.size))
    width, height = [int(np.floor(value * ratio + .5)) for value in photo.size]
    pixels = evaluation.native_resize(np.asarray(photo, np.float32), width, height, quantize=True)
    return Image.fromarray(pixels), pixels.astype(np.float32)


def save_mask(photo, alpha, path):
    result = photo.convert("RGBA")
    result.putalpha(Image.fromarray(alpha).resize(photo.size, Image.Resampling.BILINEAR))
    result.save(path)


def sample_region(pixels, crop, side=1024):
    height, width = pixels.shape[:2]
    positions = (np.arange(side, dtype=np.float32)+.5)/side
    xx = np.clip((crop[0]+positions*(crop[2]-crop[0]))*width-.5, 0, width-1)
    yy = np.clip((crop[1]+positions*(crop[3]-crop[1]))*height-.5, 0, height-1)
    x0, y0 = xx.astype(int), yy.astype(int)
    x1, y1 = np.minimum(x0+1, width-1), np.minimum(y0+1, height-1)
    dx, dy = (xx-x0)[None, :, None], (yy-y0)[:, None, None]
    top = pixels[y0[:, None], x0[None, :]]*(1-dx)+pixels[y0[:, None], x1[None, :]]*dx
    bottom = pixels[y1[:, None], x0[None, :]]*(1-dx)+pixels[y1[:, None], x1[None, :]]*dx
    return np.asarray(top*(1-dy)+bottom*dy, np.float32)


def unproject_mask(logits, crop):
    positions = (np.arange(512, dtype=np.float32)+.5)/512
    xx = np.clip((positions-crop[0])/(crop[2]-crop[0])*256-.5, 0, 255)
    yy = np.clip((positions-crop[1])/(crop[3]-crop[1])*256-.5, 0, 255)
    x0, y0 = xx.astype(int), yy.astype(int)
    x1, y1 = np.minimum(x0+1, 255), np.minimum(y0+1, 255)
    dx, dy = (xx-x0)[None, :], (yy-y0)[:, None]
    values = ((logits[y0[:, None], x0[None, :]]*(1-dx)+logits[y0[:, None], x1[None, :]]*dx)*(1-dy)
              +(logits[y1[:, None], x0[None, :]]*(1-dx)+logits[y1[:, None], x1[None, :]]*dx)*dy)
    inside = ((positions >= crop[0]) & (positions <= crop[2]))[None, :] & ((positions >= crop[1]) & (positions <= crop[3]))[:, None]
    return np.where(inside, np.clip(values+.5, 0, 1), 0).astype(np.float32)


def held_contour(alpha):
    tent = np.array([1, 2, 1], np.float32)
    coverage = cv2.sepFilter2D((alpha > 127).astype(np.float32), -1, tent, tent)
    coverage[[0, -1], :] = coverage[:, [0, -1]] = 0
    output = cv2.resize(coverage, None, fx=2, fy=2, interpolation=cv2.INTER_LINEAR)
    return (output >= 8).astype(np.uint8) * 255


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cases", type=pathlib.Path, default=ROOT / "tests/food-cutout/cases.json")
    parser.add_argument("--output", type=pathlib.Path, required=True)
    parser.add_argument("--case", action="append")
    parser.add_argument("--prompt-decoder", type=pathlib.Path)
    parser.add_argument("--policy-runner", type=pathlib.Path)
    parser.add_argument("--reference-decoder", type=pathlib.Path)
    parser.add_argument("--preserve-original", action="store_true")
    parser.add_argument("--selection-detail", action="store_true")
    parser.add_argument("--reference-expansion", action="store_true", help="Compare with the prior expansion rule")
    args = parser.parse_args()
    if not args.reference_expansion and not args.policy_runner:
        parser.error("Current automatic expansion requires --policy-runner")
    args.output.mkdir(parents=True, exist_ok=True)
    corpus = json.loads(args.cases.read_text(encoding="utf-8"))
    manifest = json.loads((ROOT / "assets/models/model_manifest.json").read_text(encoding="utf-8"))
    for model in (manifest["full"], manifest["refiner"]["encoder"], manifest["refiner"]["decoder"]):
        with (ROOT / "build/deps/vision" / model["file"]).open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != model["sha256"]:
                raise ValueError("Model digest differs from manifest")
    cases = sorted(corpus["cases"], key=lambda case: (-case.get("failureCount", 0), case["priority"], case["id"]))
    reports = []
    for case in cases:
        if case["role"] != "source" or args.case and case["id"] not in args.case:
            continue
        start = time.perf_counter()
        destination = args.output / case["id"]
        destination.mkdir(exist_ok=True)
        photo, pixels = imported_image(args.cases.parent / case["file"], args.preserve_original)
        photo.save(destination / "input.jpg", quality=95)
        sampled = antialiased_rgb(pixels.astype(np.uint8)).astype(np.float32)
        primary, _ = evaluation.mnn(ROOT / "build/deps/vision" / manifest["full"]["file"],
                                   {None: (sampled / max(1, sampled.max()) - .5).transpose(2, 0, 1)[None]})
        old = primary[manifest["full"]["output_name"]][0, 0]
        old = np.floor((old - old.min()) / max(1e-6, old.max()-old.min()) * 255) / 255
        np.save(destination / "primary.npy", old)
        save_mask(photo, evaluation.clean(old), destination / "primary.png")
        held = False
        if args.policy_runner and not args.reference_expansion:
            rgb_path, scores = destination / "sampled.rgb", destination / "saliency.f32"
            held_path = destination / "held.alpha"
            sampled.astype(np.uint8).tofile(rgb_path)
            old.astype(np.float32).tofile(scores)
            held = json.loads(subprocess.check_output([str(args.policy_runner), "held", str(scores),
                              str(rgb_path), "512", str(photo.width), str(photo.height), str(held_path)], text=True))
            if held:
                old = np.fromfile(held_path, np.uint8).reshape(512, 512).astype(np.float32) / 255
        encoder_pixels = evaluation.native_resize(pixels, 1024, 1024)
        data = ((encoder_pixels / 255 - [.485, .456, .406]) / [.229, .224, .225]).transpose(2, 0, 1)[None]
        features, _ = evaluation.mnn(ROOT / "build/deps/vision" / manifest["refiner"]["encoder"]["file"], {"image": data})
        reference_decoder = args.reference_decoder or ROOT / "build/deps/vision" / manifest["refiner"]["decoder"]["file"]
        def reference_inputs(requested):
            if args.reference_decoder or manifest["refiner"].get("prompt_schema") is None:
                return {**features, "box": requested}
            return decoder_inputs(features, requested)
        y, x = np.where(old > .5)
        box = np.array([x.min(), y.min(), x.max()+1, y.max()+1], np.float32)*2
        prompts = [("tight", box)] + [(str(margin), box + np.array([-1,-1,1,1])*1024*margin) for margin in (.04, .08)]
        if case.get("selectionBox"):
            prompts.append(("selection", np.array(case["selectionBox"], np.float32)*1024))
        candidates, tight_candidates, scores_report = [], [], []
        for name, prompt in prompts:
            values, _ = evaluation.mnn(reference_decoder, reference_inputs(np.clip(prompt, 0, 1023).reshape(1, 2, 2)))
            for index, (logits, score) in enumerate(zip(values["masks"][0], values["scores"][0])):
                alpha = np.clip(evaluation.resize_float(logits) + .5, 0, 1)
                np.save(destination / f"{name}-{index}.npy", alpha)
                save_mask(photo, evaluation.clean(alpha), destination / f"{name}-{index}.png")
                scores_report.append({"prompt": name, "index": index, "score": float(score)})
                if name in ("0.04", "0.08"):
                    candidates.append((name, index, float(score), alpha))
                elif name == "tight":
                    tight_candidates.append((float(score), alpha))
        old_path = destination / "primary.f32"
        old.astype(np.float32).tofile(old_path)
        rejected_expansion = False
        def check_expansion(candidate):
            nonlocal rejected_expansion
            candidate_path = destination / "expansion-candidate.f32"
            candidate.astype(np.float32).tofile(candidate_path)
            accepted = json.loads(subprocess.check_output([str(args.policy_runner), "expand", str(old_path),
                                                          str(candidate_path)], text=True))
            rejected_expansion |= not accepted
            return accepted

        held_score = 0.
        if held:
            baseline = old
            for score, candidate in tight_candidates:
                path = destination / "held-candidate.f32"
                candidate.astype(np.float32).tofile(path)
                if score > held_score and json.loads(subprocess.check_output([str(args.policy_runner), "held-check",
                                                    str(old_path), str(path), str(score)], text=True)):
                    baseline, held_score = candidate, score
        else:
            baseline = evaluation.standard_refinement(old, candidates, None if args.reference_expansion else check_expansion)
        conservative_trim = False
        if rejected_expansion and np.array_equal(baseline, old):
            best_trim = .90
            for score, candidate in tight_candidates:
                if score < best_trim:
                    continue
                path = destination / "trim-candidate.f32"
                candidate.astype(np.float32).tofile(path)
                if json.loads(subprocess.check_output([str(args.policy_runner), "trim", str(old_path),
                                                      str(path), str(score)], text=True)):
                    baseline, best_trim, conservative_trim = candidate, score, True
        # The production focused fallback is evaluated only when ordinary expansion failed.
        if not held and np.array_equal(baseline, old):
            core = largest_component(old > .9)
            outline = largest_component(old > .8)
            yy, xx = np.where(outline)
            if core.any() and xx.size:
                prompt = np.array([xx.min()*2, yy.min()*2, (xx.max()+1)*2, (yy.max()+1)*2], np.float32)
                values, _ = evaluation.mnn(reference_decoder, reference_inputs(np.clip(prompt, 0, 1023).reshape(1, 2, 2)))
                detail = encoder_pixels[::2, ::2]
                light = (detail.mean(axis=2)>170) & (detail.max(axis=2)-detail.min(axis=2)<45)
                best = .85
                for logits, score in zip(values["masks"][0], values["scores"][0]):
                    candidate = focused_mask(old, np.clip(evaluation.resize_float(logits)+.5, 0, 1), light, score)
                    if candidate is not None and score >= best:
                        baseline, best = candidate, score
        alpha = evaluation.clean(baseline)
        if held:
            alpha = held_contour(alpha)
        np.save(destination / "baseline.npy", baseline)
        save_mask(photo, alpha, destination / "baseline.png")
        prompted = []
        correction = baseline
        best_correction = .85
        best_selection = -1
        selection = None
        detail_accepted = False
        if args.prompt_decoder:
            if not args.policy_runner:
                raise ValueError("Prompt evaluation requires the production policy runner")
            manual_path = destination / "manual-reference.f32"
            (cv2.resize(alpha, (512,512)).astype(np.float32)/255).tofile(manual_path)
            selection_features = None
            crop = None
            point_prompts = [("point-tight", box), ("point-wide", box + np.array([-1,-1,1,1])*1024*.04)]
            if held:
                point_prompts = []
            if case.get("selectionBox"):
                selected_box = np.array(case["selectionBox"], np.float32)*1024
                point_prompts.extend([("selected-guided", selected_box), ("selected-box", selected_box)])
            for name, requested in point_prompts:
                requested = np.clip(requested, 0, 1023)
                is_selection = name.startswith("selected")
                point_mode = "selection-point" if is_selection else "point"
                reference_path = manual_path if is_selection else old_path
                point = json.loads(subprocess.check_output([str(args.policy_runner), point_mode, str(reference_path),
                                                            *map(str, requested)], text=True))
                model_box = requested
                model_features = features
                if is_selection:
                    if selection_features is None:
                        bounds = requested/1024
                        margin = (bounds[2:]-bounds[:2])*.1
                        crop = np.concatenate([np.maximum(0, bounds[:2]-margin), np.minimum(1, bounds[2:]+margin)]).astype(np.float32)
                        crop_pixels = sample_region(pixels, crop)
                        crop_data = ((crop_pixels/255-[.485,.456,.406])/[.229,.224,.225]).transpose(2,0,1)[None]
                        selection_features, _ = evaluation.mnn(ROOT / "build/deps/vision" / manifest["refiner"]["encoder"]["file"], {"image": crop_data})
                    scale = crop[2:]-crop[:2]
                    model_box = ((requested.reshape(2,2)-crop[:2]*1024)/scale).reshape(4)
                    point = (np.asarray(point)-crop[:2]*1024)/scale
                    model_features = selection_features
                if name == "selected-box":
                    point = None
                values, _ = evaluation.mnn(args.prompt_decoder, decoder_inputs(model_features, model_box, point))
                for index, (logits, score) in enumerate(zip(values["masks"][0], values["scores"][0])):
                    candidate = unproject_mask(logits, crop) if is_selection else np.clip(evaluation.resize_float(logits)+.5, 0, 1)
                    candidate_path = destination / f"{name}-{index}.f32"
                    candidate.astype(np.float32).tofile(candidate_path)
                    save_mask(photo, evaluation.clean(candidate), destination / f"{name}-{index}.png")
                    accepted = False
                    quality = -1
                    if is_selection:
                        selected_path = destination / f"{name}-{index}-supported.f32"
                        quality = float(subprocess.check_output([str(args.policy_runner), "select", str(reference_path),
                                                               str(candidate_path), *map(str, requested), str(float(score)), str(selected_path)], text=True))
                        if quality > best_selection:
                            selection = np.fromfile(selected_path, np.float32).reshape(512,512)
                            best_selection = quality
                    else:
                        corrected_path = destination / "corrected.f32"
                        accepted = json.loads(subprocess.check_output([str(args.policy_runner), "correct", str(old_path),
                                                                      str(candidate_path), str(float(score)), str(corrected_path)], text=True))
                        if accepted and score >= best_correction:
                            correction = np.fromfile(corrected_path, np.float32).reshape(512, 512)
                            best_correction = float(score)
                    prompted.append({"prompt": name, "index": index, "score": float(score),
                                     "accepted": accepted, "selectionQuality": quality})
            save_mask(photo, alpha if held else evaluation.clean(correction), destination / "automatic.png")
            if selection is not None:
                save_mask(photo, evaluation.clean(selection), destination / "selection-box-preview.png")
                if args.selection_detail:
                    chosen_path = destination / "selection-box-preview.f32"
                    selection.astype(np.float32).tofile(chosen_path)
                    point_mode = "selection-point"
                    anchor = json.loads(subprocess.check_output([str(args.policy_runner), point_mode, str(manual_path),
                                                                *map(str, requested)], text=True))
                    anchor = (np.asarray(anchor)-crop[:2]*1024)/(crop[2:]-crop[:2])
                    values, _ = evaluation.mnn(args.prompt_decoder, center_point_inputs(selection_features, anchor))
                    best_detail = -1
                    for index, (logits, score) in enumerate(zip(values["masks"][0], values["scores"][0])):
                        candidate_path = destination / f"selected-center-{index}.f32"
                        supported_path = destination / f"selected-center-{index}-supported.f32"
                        unproject_mask(logits, crop).tofile(candidate_path)
                        subprocess.check_output([str(args.policy_runner), "select", str(manual_path), str(candidate_path),
                                                 *map(str, requested), str(float(score)), str(supported_path)], text=True)
                        quality = float(subprocess.check_output([str(args.policy_runner), "detail", str(chosen_path),
                                                                str(supported_path), *map(str, requested), str(float(score))], text=True))
                        supported = np.fromfile(supported_path, np.float32).reshape(512, 512)
                        save_mask(photo, evaluation.clean(supported), destination / f"selected-center-{index}.png")
                        if quality > best_detail:
                            selection, best_detail, detail_accepted = supported, quality, True
                        prompted.append({"prompt":"selected-center", "index":index,"score":float(score),"detailQuality":quality})
                save_mask(photo, evaluation.clean(selection), destination / "selection.png")
        report = {"id": case["id"], "priority": case["priority"], "candidates": scores_report,
                  "prompted": prompted, "selectionAccepted": selection is not None,
                  "detailAccepted": detail_accepted, "heldSubject": held, "heldOutlineScore": held_score,
                  "rejectedExpansion": rejected_expansion, "conservativeTrim": conservative_trim,
                  "desktopSeconds": round(time.perf_counter()-start, 3),
                  "scope": "Desktop MNN with preserved source and bounded decode simulation" if args.preserve_original
                  else "Desktop MNN with import-size/JPEG92 simulation. Device decoding and JNI remain unverified."}
        reports.append(report)
        print(json.dumps(report), flush=True)
        (args.output / "report.json").write_text(json.dumps(reports, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
