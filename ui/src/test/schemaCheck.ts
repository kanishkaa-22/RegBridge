/**
 * A small checker for "does this JSON match this schema of openapi.json": types (incl. null), required and
 * undeclared properties, enums, arrays, $ref and anyOf. Enough for the shapes this API uses; it reports every
 * mismatch with its path, e.g. "$.items[0].requirement.current: expected boolean, got string".
 */
type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
type Schema = {
  $ref?: string;
  anyOf?: Schema[];
  type?: string | string[];
  enum?: unknown[];
  properties?: Record<string, Schema>;
  required?: string[];
  additionalProperties?: boolean | Schema;
  items?: Schema;
};
export interface Spec {
  components: { schemas: Record<string, Schema> };
}

function typeOf(value: Json): string {
  if (value === null) {
    return "null";
  }
  if (Array.isArray(value)) {
    return "array";
  }
  if (typeof value === "number") {
    return Number.isInteger(value) ? "integer" : "number";
  }
  return typeof value;
}

function typeMatches(expected: string, actual: string): boolean {
  return expected === actual || (expected === "number" && actual === "integer");
}

export function check(value: Json, schema: Schema, spec: Spec, path = "$"): string[] {
  if (schema.$ref) {
    const name = schema.$ref.slice("#/components/schemas/".length);
    const target = spec.components.schemas[name];
    return target ? check(value, target, spec, path) : [`${path}: unknown schema ${name}`];
  }
  if (schema.anyOf) {
    const results = schema.anyOf.map((option) => check(value, option, spec, path));
    return results.some((problems) => problems.length === 0) ? [] : results.flat();
  }
  const actual = typeOf(value);
  const types = schema.type === undefined ? [] : Array.isArray(schema.type) ? schema.type : [schema.type];
  if (types.length > 0 && !types.some((type) => typeMatches(type, actual))) {
    return [`${path}: expected ${types.join(" or ")}, got ${actual}`];
  }
  if (value === null) {
    return [];
  }
  if (schema.enum && !schema.enum.includes(value)) {
    return [`${path}: ${JSON.stringify(value)} is not one of ${JSON.stringify(schema.enum)}`];
  }
  const problems: string[] = [];
  if (Array.isArray(value) && schema.items) {
    value.forEach((element, index) => problems.push(...check(element, schema.items!, spec, `${path}[${index}]`)));
  }
  if (actual === "object" && schema.properties) {
    const object = value as Record<string, Json>;
    for (const name of schema.required ?? []) {
      if (!(name in object)) {
        problems.push(`${path}.${name}: required but missing`);
      }
    }
    for (const [name, field] of Object.entries(object)) {
      const declared = schema.properties[name];
      if (declared) {
        problems.push(...check(field, declared, spec, `${path}.${name}`));
      } else if (schema.additionalProperties !== true) {
        problems.push(`${path}.${name}: not in the schema`);
      }
    }
  }
  return problems;
}
