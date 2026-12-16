"""Export only EdgeTAM's single-image modules; no video memory or old SAM workflow."""
import argparse
import pathlib
import sys
ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT / "build/deps/edgetam/python"), str(ROOT / "build/deps/edgetam/source"), str(ROOT / "build/deps/vision/python")]
import torch
import timm.models
original_create = timm.models.create_model
def offline_create(*args, **kwargs):
    kwargs["pretrained"] = False
    return original_create(*args, **kwargs)
timm.models.create_model = offline_create
from sam2.build_sam import build_sam2

class Encoder(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model
    def forward(self, image):
        features = self.model.forward_image(image)["backbone_fpn"]
        return features[2] + self.model.no_mem_embed.reshape(1, 256, 1, 1), features[0], features[1]

class Decoder(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.prompt = model.sam_prompt_encoder
        self.decoder = model.sam_mask_decoder
        self.register_buffer("pe", self.prompt.get_dense_pe())
        self.register_buffer("prompt_embeddings", torch.cat(
            [self.prompt.point_embeddings[index].weight for index in range(4)]
            + [self.prompt.not_a_point_embed.weight], dim=0))

    def forward(self, embedding, high0, high1, points, point_types):
        # Three slots support the established box + padding prompt as well as
        # a box + positive point. One-hot types avoid boolean-index conversion.
        coords = ((points + .5) / 1024.0 * 2.0 - 1.0)
        encoded = coords @ self.prompt.pe_layer.positional_encoding_gaussian_matrix
        encoded = encoded * (2.0 * 3.141592653589793)
        positional = torch.cat([torch.sin(encoded), torch.cos(encoded)], dim=-1)
        sparse = positional * (1 - point_types[:, :, 4:5]) + point_types @ self.prompt_embeddings
        dense = self.prompt.no_mask_embed.weight.reshape(1,256,1,1).expand(1,256,64,64)
        result = self.decoder(image_embeddings=embedding, image_pe=self.pe,
            sparse_prompt_embeddings=sparse, dense_prompt_embeddings=dense,
            multimask_output=True, repeat_image=False, high_res_features=[high0, high1])
        return result[0], result[1]

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=pathlib.Path, default=ROOT / "build/deps/edgetam/export")
    args = parser.parse_args()
    torch.set_num_threads(2)
    destination = args.output
    destination.mkdir(parents=True, exist_ok=True)
    model = build_sam2("configs/edgetam.yaml", str(ROOT / "build/deps/edgetam/edgetam.pt"), device="cpu", apply_postprocessing=False)
    image = torch.zeros(1, 3, 1024, 1024)
    encoder, decoder = Encoder(model).eval(), Decoder(model).eval()
    with torch.no_grad():
        features = encoder(image)
        torch.onnx.export(encoder, (image,), str(destination / "encoder.onnx"), opset_version=17,
            input_names=["image"], output_names=["embedding", "high0", "high1"])
        points = torch.tensor([[[200., 200.], [800., 800.], [0., 0.]]])
        point_types = torch.zeros(1, 3, 5)
        point_types[0, 0, 2] = 1
        point_types[0, 1, 3] = 1
        point_types[0, 2, 4] = 1
        torch.onnx.export(decoder, (*features, points, point_types),
            str(destination / "decoder.onnx"), opset_version=17,
            input_names=["embedding", "high0", "high1", "points", "point_types"], output_names=["masks", "scores"])
    print("Exported single-image encoder and three-slot prompt decoder", flush=True)
