// Texto de una respuesta como bloques planos (SPEC-019 R5): sin enlaces ni imágenes activos y sin marcado crudo.
export type Block = { kind: "p"; text: string } | { kind: "list"; items: string[] };

const clean = (line: string) =>
  line
    .replace(/!\[[^\]]*\]\([^)]*\)/g, "")
    .replace(/\[([^\]]*)\]\([^)]*\)/g, "$1")
    .replace(/^#{1,6}\s+/, "")
    .replace(/\*\*([^*]+)\*\*/g, "$1")
    .replace(/`([^`]*)`/g, "$1")
    .trim();

export function toBlocks(text: string): Block[] {
  const blocks: Block[] = [];
  let continued = false;
  for (const raw of text.split("\n")) {
    const item = /^\s*(?:[-*•]|\d+[.)])\s+(.*)$/.exec(raw);
    const line = clean(item?.[1] ?? raw);
    const last = blocks.at(-1);
    if (!line) {
      continued = false;
      continue;
    }
    if (item) {
      if (last?.kind === "list") last.items.push(line);
      else blocks.push({ kind: "list", items: [line] });
      continued = false;
    } else {
      if (continued && last?.kind === "p") last.text += ` ${line}`;
      else blocks.push({ kind: "p", text: line });
      continued = true;
    }
  }
  return blocks;
}
