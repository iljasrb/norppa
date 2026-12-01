#!/usr/bin/env python3
"""Fine-tune and export the optional token labeller.

The hybrid engine reads structure, and it reads names it has mined. A labeller reads the *shape* of the
words, so it can say "this span looks like an act name" for a name no vocabulary carries — the tail the
engine is weakest on. It is an optional download, never bundled, and only ever a tie-breaker.

    python3 train.py data/ out/ [--model distilbert-base-multilingual-cased] [--epochs 1] [--limit 40000]

Output: out/model.onnx (int8, about 30 MB), out/report.md with token accuracy and per-class figures on
the held-out split, and out/labels.json so the Kotlin side cannot drift from the training label order.
"""
import argparse, json, os, sys, time
import numpy as np
import torch
from torch.utils.data import DataLoader, Dataset
from transformers import AutoModelForTokenClassification, AutoTokenizer

LABELS = ["OTHER", "ART", "TITLE", "VERSION", "EDITOR", "JUNK"]
LABEL_ID = {name: index for index, name in enumerate(LABELS)}
IGNORE = -100


class Rows(Dataset):
    def __init__(self, path, tokenizer, limit=0):
        self.items = []
        with open(path, encoding="utf-8") as handle:
            for line in handle:
                if limit and len(self.items) >= limit:
                    break
                row = json.loads(line)
                encoded = tokenizer(
                    row["tokens"], is_split_into_words=True, truncation=True, max_length=64,
                    padding="max_length",
                )
                word_ids = encoded.word_ids()
                labels = []
                previous = None
                for word in word_ids:
                    if word is None:
                        labels.append(IGNORE)
                    elif word != previous:
                        labels.append(LABEL_ID[row["labels"][word]])
                    else:
                        # A word split into pieces only teaches from its first piece.
                        labels.append(IGNORE)
                    previous = word
                self.items.append((encoded["input_ids"], encoded["attention_mask"], labels))

    def __len__(self):
        return len(self.items)

    def __getitem__(self, index):
        ids, mask, labels = self.items[index]
        return (torch.tensor(ids), torch.tensor(mask), torch.tensor(labels))


def evaluate(model, loader, device):
    model.eval()
    correct = total = 0
    confusion = np.zeros((len(LABELS), len(LABELS)), dtype=np.int64)
    with torch.no_grad():
        for ids, mask, labels in loader:
            ids, mask, labels = ids.to(device), mask.to(device), labels.to(device)
            predictions = model(input_ids=ids, attention_mask=mask).logits.argmax(-1)
            keep = labels != IGNORE
            gold = labels[keep].cpu().numpy()
            guess = predictions[keep].cpu().numpy()
            correct += int((gold == guess).sum())
            total += int(keep.sum())
            for g, p in zip(gold, guess):
                confusion[g, p] += 1
    return correct / max(total, 1), confusion


def per_class(confusion):
    lines = []
    for index, name in enumerate(LABELS):
        true_positive = confusion[index, index]
        support = confusion[index].sum()
        predicted = confusion[:, index].sum()
        precision = true_positive / predicted if predicted else 0.0
        recall = true_positive / support if support else 0.0
        f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
        lines.append((name, int(support), precision, recall, f1))
    return lines


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("data")
    ap.add_argument("out")
    ap.add_argument("--model", default="distilbert-base-multilingual-cased")
    ap.add_argument("--epochs", type=float, default=3.0)
    ap.add_argument("--limit", type=int, default=200000)
    ap.add_argument("--batch", type=int, default=64)
    ap.add_argument("--lr", type=float, default=5e-5)
    ap.add_argument("--device", default="auto", choices=["auto", "cpu", "cuda"],
                    help="cpu keeps a desktop quiet; auto uses CUDA when it is there")
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    tokenizer = AutoTokenizer.from_pretrained(args.model)
    train = Rows(os.path.join(args.data, "train.jsonl"), tokenizer, args.limit)
    test = Rows(os.path.join(args.data, "test.jsonl"), tokenizer)
    print(f"train {len(train):,}  test {len(test):,}  model {args.model}  device {torch.cuda.get_device_name(0) if torch.cuda.is_available() else 'cpu'}",
          file=sys.stderr, flush=True)

    model = AutoModelForTokenClassification.from_pretrained(
        args.model, num_labels=len(LABELS), id2label={i: n for i, n in enumerate(LABELS)},
        label2id=LABEL_ID,
    )
    device = args.device
    if device == "auto":
        device = "cuda" if torch.cuda.is_available() else "cpu"
    model.to(device)
    optimiser = torch.optim.AdamW(model.parameters(), lr=args.lr)
    # Two threads fewer than the box has, so the desktop stays usable while it trains.
    torch.set_num_threads(max(1, (os.cpu_count() or 4) - 2))
    loader = DataLoader(train, batch_size=args.batch, shuffle=True,
                        pin_memory=device == "cuda", num_workers=0)
    test_loader = DataLoader(test, batch_size=256, pin_memory=device == "cuda")

    steps = int(len(loader) * args.epochs)
    started = time.time()
    model.train()
    done = 0
    while done < steps:
        for ids, mask, labels in loader:
            ids, mask, labels = ids.to(device), mask.to(device), labels.to(device)
            with torch.autocast(device_type=device, dtype=torch.bfloat16, enabled=device == "cuda"):
                output = model(input_ids=ids, attention_mask=mask, labels=labels)
            output.loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimiser.step()
            optimiser.zero_grad()
            done += 1
            if done % 200 == 0 or done == steps:
                print(f"  step {done}/{steps}  loss {output.loss.item():.4f}  "
                      f"{time.time() - started:.0f}s", file=sys.stderr, flush=True)
            if done >= steps:
                break

    accuracy, confusion = evaluate(model, test_loader, device)
    print(f"token accuracy {accuracy:.4f}", file=sys.stderr, flush=True)

    model.save_pretrained(args.out)
    tokenizer.save_pretrained(args.out)

    onnx_path = os.path.join(args.out, "model.onnx")
    dummy = (torch.ones(1, 64, dtype=torch.long), torch.ones(1, 64, dtype=torch.long))
    torch.onnx.export(
        model, dummy, onnx_path,
        input_names=["input_ids", "attention_mask"], output_names=["logits"],
        dynamic_axes={"input_ids": {0: "batch", 1: "length"},
                      "attention_mask": {0: "batch", 1: "length"},
                      "logits": {0: "batch", 1: "length"}},
        opset_version=17,
    )
    import onnx
    from onnxruntime.quantization import quantize_dynamic, QuantType
    quantised = os.path.join(args.out, "model.int8.onnx")
    quantize_dynamic(onnx_path, quantised, weight_type=QuantType.QInt8)

    json.dump({"labels": LABELS}, open(os.path.join(args.out, "labels.json"), "w"), indent=2)
    size_mb = os.path.getsize(quantised) / 1e6
    with open(os.path.join(args.out, "report.md"), "w") as report:
        report.write(f"# Token labeller\n\nModel: `{args.model}`\n")
        report.write(f"Train rows: {len(train):,} (limit {args.limit}), epochs {args.epochs}\n")
        report.write(f"Held-out rows: {len(test):,}\n")
        report.write(f"Token accuracy: {accuracy:.4f}\n")
        report.write(f"int8 ONNX: `model.int8.onnx`, {size_mb:.1f} MB\n\n")
        report.write("| label | support | precision | recall | f1 |\n|---|---|---|---|---|\n")
        for name, support, precision, recall, f1 in per_class(confusion):
            report.write(f"| {name} | {support} | {precision:.3f} | {recall:.3f} | {f1:.3f} |\n")
    print(f"wrote {quantised} ({size_mb:.1f} MB)", file=sys.stderr, flush=True)


if __name__ == "__main__":
    main()
