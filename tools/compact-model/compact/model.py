"""A small convolutional + recurrent network with three heads: bass onsets, bass frames, drum onsets."""
from __future__ import annotations

from typing import Any

import torch
from torch import nn


class CompactNet(nn.Module):
    def __init__(self, cfg: dict[str, Any]):
        super().__init__()
        m = cfg["model"]
        mels = cfg["audio"]["mels"]
        pitches = cfg["bass"]["highMidi"] - cfg["bass"]["lowMidi"] + 1
        classes = len(cfg["drums"]["classes"])
        layers, ch_in, freq = [], 1, mels
        for ch in m["convChannels"]:
            layers += [nn.Conv2d(ch_in, ch, 3, padding=1), nn.BatchNorm2d(ch), nn.ReLU(), nn.MaxPool2d((1, 2))]   # pool frequency only
            ch_in, freq = ch, freq // 2
        self.conv = nn.Sequential(*layers)
        self.rnn = nn.GRU(ch_in * freq, m["recurrent"], num_layers=m["layers"], batch_first=True, bidirectional=True,
                          dropout=m["dropout"] if m["layers"] > 1 else 0.0)
        self.drop = nn.Dropout(m["dropout"])
        width = 2 * m["recurrent"]
        self.onset = nn.Linear(width, pitches)
        self.frame = nn.Linear(width, pitches)
        self.drums = nn.Linear(width, classes)

    def forward(self, x: torch.Tensor) -> dict[str, torch.Tensor]:
        """x: [batch, frames, mels] -> logits {onset, frame: [batch, frames, pitches]; drums: [batch, frames, classes]}."""
        z = self.conv(x.unsqueeze(1))                       # [B, C, T, F]
        z = z.permute(0, 2, 1, 3).flatten(2)                # [B, T, C*F]
        z, _ = self.rnn(z)
        z = self.drop(z)
        return {"onset": self.onset(z), "frame": self.frame(z), "drums": self.drums(z)}
