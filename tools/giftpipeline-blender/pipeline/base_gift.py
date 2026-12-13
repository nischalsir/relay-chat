"""Base contract for all Relay 3D virtual gift generators."""

from __future__ import annotations

from abc import ABC, abstractmethod
from pathlib import Path
from typing import Dict, List, Tuple

import bpy


class BaseGiftGenerator(ABC):
    """Reusable base class enforcing consistent build/animation/export behavior."""

    gift_id: str = ""
    tier: str = "common"

    def __init__(self, output_dir: Path, config: Dict) -> None:
        self.output_dir = output_dir
        self.config = config
        self.root_object: bpy.types.Object | None = None

    @abstractmethod
    def build_materials(self) -> Dict[str, bpy.types.Material]:
        """Generate procedural textures and glTF-compatible PBR materials."""

    @abstractmethod
    def build_geometry(self, materials: Dict[str, bpy.types.Material]) -> bpy.types.Object:
        """Build the 3D asset hierarchy and return the single root Empty object."""

    @abstractmethod
    def build_animations(self) -> None:
        """Author separate 'entry', 'main', and 'exit' NLA animation tracks."""

    def preview_shots(self) -> List[Tuple[str, str, int]]:
        """Default (filename, clip_name, frame) shots for studio preview renders."""
        return [
            ("preview_entry.png", "entry", 18),
            ("preview_main.png", "main", 15),
        ]

    def build(self) -> bpy.types.Object:
        """Execute full deterministic asset creation."""
        materials = self.build_materials()
        self.root_object = self.build_geometry(materials)
        self.build_animations()
        return self.root_object