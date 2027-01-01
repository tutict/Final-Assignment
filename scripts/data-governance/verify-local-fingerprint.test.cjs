const test = require('node:test');
const assert = require('node:assert/strict');
const {compare, lineEndingEquivalent, explicitUTF8Renderer} = require('./verify-local-fingerprint.cjs');
const bytes = text => Buffer.from(text, 'utf8').toString('base64');
function fixture() {
  return {target: {host: '127.0.0.1', port: '3306', database: 'traffic', serverUuid: 'original'},
    sessionTimeZone: '+00:00', tables: [{name: 'appeal_record', data: {count: 2, sha256: 'data'}, schema: {count: 1, sha256: '255'}}],
    objects: {foreignKeys: {count: 1, sha256: 'fk'}},
    definitions: {'TABLE#appeal_record': {'Create Table': bytes("CREATE TABLE `appeal_record` (\n  `rejection_reason` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT '不予受理原因'\n)")}}};
}
test('local UP accepts only one width change and identical original data', () => {
  const source = fixture(), target = structuredClone(source);
  target.tables[0].schema.sha256 = '500';
  target.definitions['TABLE#appeal_record']['Create Table'] = bytes(Buffer.from(source.definitions['TABLE#appeal_record']['Create Table'], 'base64').toString().replace('varchar(255)', 'varchar(500)'));
  assert.equal(compare(source, target, 'local-up').fullColumnDataUnchanged, true);
  const explicitCharset = structuredClone(target);
  explicitCharset.definitions['TABLE#appeal_record']['Create Table'] = bytes(Buffer.from(target.definitions['TABLE#appeal_record']['Create Table'], 'base64').toString().replace(' COLLATE', ' CHARACTER SET utf8mb4 COLLATE'));
  assert.equal(compare(source, explicitCharset, 'local-up').checks[0].accepted[0].originalCharsetMadeExplicit, true);
  const changedCharset = structuredClone(explicitCharset);
  changedCharset.definitions['TABLE#appeal_record']['Create Table'] = bytes(Buffer.from(explicitCharset.definitions['TABLE#appeal_record']['Create Table'], 'base64').toString().replace('CHARACTER SET utf8mb4', 'CHARACTER SET latin1'));
  assert.throws(() => compare(source, changedCharset, 'local-up'));
  const changedComment = structuredClone(target);
  changedComment.definitions['TABLE#appeal_record']['Create Table'] = bytes('altered comment');
  assert.throws(() => compare(source, changedComment, 'local-up'));
  const changedData = structuredClone(target);
  changedData.tables[0].data.sha256 = 'lost row';
  assert.throws(() => compare(source, changedData, 'local-up'));
  const changedFK = structuredClone(target);
  changedFK.objects.foreignKeys.sha256 = 'changed FK';
  assert.throws(() => compare(source, changedFK, 'local-up'));
});
test('restore charset renderer equivalence requires matching column attributes', () => {
  const source = fixture(), target = structuredClone(source);
  target.target.serverUuid = 'restore';
  target.definitions['TABLE#appeal_record']['Create Table'] = bytes(Buffer.from(source.definitions['TABLE#appeal_record']['Create Table'], 'base64').toString().replace(' COLLATE', ' CHARACTER SET utf8mb4 COLLATE'));
  assert.equal(compare(source, target, 'restore').completeDDLObjects, 1);
  target.tables[0].schema.sha256 = 'different charset';
  assert.throws(() => compare(source, target, 'restore'));
  const literal = "COMMENT ' CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci'";
  assert.equal(explicitUTF8Renderer(literal), literal);
  assert.equal(explicitUTF8Renderer(' CHARACTER SET latin1 COLLATE latin1_swedish_ci'), ' CHARACTER SET latin1 COLLATE latin1_swedish_ci');
});
test('routine newline equivalence never changes quoted values or identifiers', () => {
  assert.equal(lineEndingEquivalent("BEGIN\r\n SELECT 'text';\r\nEND", "BEGIN\n SELECT 'text';\nEND", ''), true);
  for (const quote of ["'", '"', '`']) {
    assert.equal(lineEndingEquivalent('SELECT ' + quote + 'a\r\nb' + quote, 'SELECT ' + quote + 'a\nb' + quote, ''), false);
  }
  assert.equal(lineEndingEquivalent("SELECT 'unclosed\r\n", "SELECT 'unclosed\n", ''), false);
});
