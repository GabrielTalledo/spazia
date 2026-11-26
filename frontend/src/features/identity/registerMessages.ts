// Registra el catálogo de la identidad al cargar cualquier módulo que lo usa (catálogo único, FE-96).
import { registerMessages } from "../../i18n";
import { identityMessages } from "./messages";

registerMessages(identityMessages);
