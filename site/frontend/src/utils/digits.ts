/** Arabic-Indic (٠-٩) and Persian (۰-۹) digits typed on Arabic keyboards become 0-9, and the Arabic decimal sign (٫) a dot. */
export function toLatinDigits(value: string): string {
  return value
    .replace(/\u066B/g, '.')
    .replace(/[٠-٩]/g, (d) => String(d.charCodeAt(0) - 0x0660))
    .replace(/[۰-۹]/g, (d) => String(d.charCodeAt(0) - 0x06f0));
}
