"""Interfaz web del emulador (02 §8.4, FE-63): servidor local con vista en vivo, controles y réplica de la pantalla."""

from .server import create_app, run_ui, serve

__all__ = ["create_app", "run_ui", "serve"]
