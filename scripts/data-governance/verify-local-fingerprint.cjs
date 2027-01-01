// Read-only comparison. Prints hashes and field names, never original row values.
const fs = require('node:fs');
const assert = require('node:assert/strict');

function quotedNewline(sql, noBackslash) {
  let quote = '', line = false, block = false;
  for (let i = 0; i < sql.length; i++) {
    const c = sql[i], next = sql[i + 1];
    if (line) { if (c === '\r' || c === '\n') line = false; continue; }
    if (block) { if (c === '*' && next === '/') { block = false; i++; } continue; }
    if (quote) {
      if (c === '\r' || c === '\n') return true;
      if (c === '\\' && !noBackslash) { i++; continue; }
      if (c === quote) { if (next === quote) i++; else quote = ''; }
      continue;
    }
    if (c === "'" || c === '"' || c === '`') { quote = c; continue; }
    if (c === '#' || c === '-' && next === '-' && /\s/.test(sql[i + 2] || '')) {
      line = true; if (c === '-') i++; continue;
    }
    if (c === '/' && next === '*') { block = true; i++; }
  }
  // An unclosed construct is not eligible for normalization.
  return quote !== '' || block;
}

function lineEndingEquivalent(a, b, mode) {
  if (a === b) return true;
  if (a === null || b === null) return false;
  const noBackslash = mode.split(',').includes('NO_BACKSLASH_ESCAPES');
  return !quotedNewline(a, noBackslash) && !quotedNewline(b, noBackslash)
    && a.replace(/\r\n/g, '\n') === b.replace(/\r\n/g, '\n');
}

// MySQL 8.4 renders a redundant charset before a column's utf8mb4 COLLATE.
// Remove only that exact token outside quotes. The caller must also prove all
// information_schema column attributes (including charset/collation) identical.
function explicitUTF8Renderer(sql) {
  let result = '', quote = '';
  for (let i = 0; i < sql.length; i++) {
    const c = sql[i], next = sql[i + 1];
    if (quote) {
      result += c;
      if (c === '\\') { result += next || ''; i++; continue; }
      if (c === quote) { if (next === quote) { result += next; i++; } else quote = ''; }
      continue;
    }
    if (c === "'" || c === '"' || c === '`') { quote = c; result += c; continue; }
    const extra = ' CHARACTER SET utf8mb4';
    if (sql.startsWith(extra, i) && /^ COLLATE utf8mb4_[a-z0-9_]+\b/.test(sql.slice(i + extra.length))) {
      i += extra.length - 1; continue;
    }
    result += c;
  }
  return result;
}

const decode = value => value === null ? null : Buffer.from(value, 'base64').toString('utf8');
const sortedKeys = object => Object.keys(object).sort();
const read = path => JSON.parse(fs.readFileSync(path, 'utf8').replace(/^\uFEFF/, ''));

function compare(source, target, stage) {
  assert.ok(['restore', 'local-up'].includes(stage));
  assert.equal(source.target.database, target.target.database);
  if (stage === 'restore') assert.notEqual(source.target.serverUuid, target.target.serverUuid);
  else assert.deepEqual(source.target, target.target);
  assert.equal(source.sessionTimeZone, '+00:00');
  assert.equal(target.sessionTimeZone, '+00:00');
  const sourceTables = new Map(source.tables.map(t => [t.name, t]));
  const targetTables = new Map(target.tables.map(t => [t.name, t]));
  assert.deepEqual([...sourceTables.keys()].sort(), [...targetTables.keys()].sort());
  const dataChanges = [...sourceTables].filter(([name, t]) =>
    JSON.stringify(t.data) !== JSON.stringify(targetTables.get(name).data)).map(([name]) => name);
  const schemaChanges = [...sourceTables].filter(([name, t]) =>
    JSON.stringify(t.schema) !== JSON.stringify(targetTables.get(name).schema)).map(([name]) => name);
  assert.deepEqual(dataChanges, [], 'full-column data changed');
  assert.deepEqual(schemaChanges, stage === 'restore' ? [] : ['appeal_record']);
  assert.deepEqual(sortedKeys(source.definitions), sortedKeys(target.definitions));
  const checks = [];
  for (const key of sortedKeys(source.definitions)) {
    const a = source.definitions[key], b = target.definitions[key];
    assert.deepEqual(sortedKeys(a), sortedKeys(b), `DDL field set changed: ${key}`);
    const different = sortedKeys(a).filter(field => a[field] !== b[field]);
    const accepted = [];
    for (const field of different) {
      const original = decode(a[field]), actual = decode(b[field]);
      if (stage === 'restore' && key.startsWith('TRIGGER#') && field === 'Created') {
        assert.notEqual(original, null); assert.notEqual(actual, null);
        accepted.push({field, reason: 'trigger metadata recreated during restore', source: original, target: actual});
        continue;
      }
      if (stage === 'local-up' && key === 'TABLE#appeal_record' && field === 'Create Table') {
        const pattern = /(`rejection_reason` varchar\()255(\))/g;
        assert.equal([...original.matchAll(pattern)].length, 1);
        const expected = original.replace(pattern, (_match, start, end) => start + '500' + end);
        // ALTER on MySQL 8.0 can make the original utf8mb4 charset explicit for
        // this modified column. No other column or token is normalized here.
        const explicitExpected = expected.replace(/(`rejection_reason` varchar\(500\))(?= COLLATE utf8mb4_[a-z0-9_]+\b)/,
          '$1 CHARACTER SET utf8mb4');
        assert.ok(actual === expected || actual === explicitExpected, 'DDL changed beyond the intended width/original utf8mb4 rendering');
        accepted.push({field, reason: 'only rejection_reason varchar(255) to varchar(500)',
          originalCharsetMadeExplicit: actual !== expected});
        continue;
      }
      if (stage === 'restore' && key.startsWith('TABLE#') && field === 'Create Table'
          && explicitUTF8Renderer(original) === explicitUTF8Renderer(actual)) {
        accepted.push({field, reason: 'only redundant explicit utf8mb4 charset rendering; all column schema fields match'});
        continue;
      }
      assert.ok(['Create Table', 'Create View', 'Create Procedure', 'Create Function', 'SQL Original Statement'].includes(field)
        && stage === 'restore' && lineEndingEquivalent(original, actual, a.sql_mode ? decode(a.sql_mode) : ''),
        `unexpected complete DDL difference: ${key}.${field}`);
      accepted.push({field, reason: 'only CRLF/LF outside quoted literals and identifiers',
        sourceCRLF: (original.match(/\r\n/g) || []).length, targetCRLF: (actual.match(/\r\n/g) || []).length});
    }
    checks.push({key, rawDifferentFields: different, accepted});
  }
  assert.deepEqual(sortedKeys(source.objects), sortedKeys(target.objects));
  const objectChanges = sortedKeys(source.objects).filter(key => JSON.stringify(source.objects[key]) !== JSON.stringify(target.objects[key]));
  assert.ok(stage === 'restore' ? objectChanges.every(k => ['routines', 'triggers'].includes(k)) : objectChanges.length === 0);
  if (stage === 'local-up') assert.equal(checks.filter(c => c.rawDifferentFields.length > 0).length, 1);
  return {stage, sourceTarget: source.target, target: target.target, tables: source.tables.length,
    fullColumnDataUnchanged: true, schemaChanges, completeDDLObjects: checks.length, objectChanges, checks};
}

if (require.main === module) {
  const [stage, sourcePath, targetPath] = process.argv.slice(2);
  console.log(JSON.stringify(compare(read(sourcePath), read(targetPath), stage), null, 2));
}
module.exports = {compare, lineEndingEquivalent, explicitUTF8Renderer};
