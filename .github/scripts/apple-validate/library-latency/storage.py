"""Add first-occurrence timings on the real offline reader path (both revisions)."""
import hashlib
import re
from pathlib import Path


def mark(name):
    return f'me.thenano.yamibo.yamibo_app.LatencyProbe.mark("{name}")'


def edit(source, match, replacement):
    assert source.count(match) == 1, match
    return source.replace(match, replacement)


library = next(Path("shared/src/commonMain").rglob("OfflineLibrary.kt"))
s = library.read_text(encoding="utf8")
start = s.index("suspend fun covered(")
end = s.index("suspend fun ", start + 1)
part = s[start:end]
match = "val state = state(storage, owner, key.tid)"
part = edit(part, match, f'{mark("stateBegin")}\n            {match}\n            {mark("stateReady")}')
match = "checkNotNull(page(storage, owner, state, saved))"
part = edit(part, match, match + ' .also { ' + mark("postsReady") + ' }')
s = s[:start] + part + s[end:]
if "private fun session(" in s:
    match = "val keys = legacy.libraryKeys"
    s = edit(s, match, mark("sessionCold") + '\n        ' + match)
    match = "val prior = keys.read(slot)"
    s = edit(s, match, f'{mark("keyReadBegin")}\n        {match}\n        {mark("keyReadEnd")}')
    match = "signer.verify(checkNotNull(files.text(storage, path)))"
    s = edit(s, match, match + '.also { ' + mark("catalogVerified") + ' }')
library.write_text(s, encoding="utf8")

repo = library.with_name("DownloadRepositoryImpl.kt")
s = repo.read_text(encoding="utf8")
if 'private val indexKey by lazy' in s:
    match = 'deviceKeys.read(DEVICE_INDEX_SLOT)' if 'private val storedIndexKey by lazy' in s else 'deviceKeys.read(slot)'
    s = edit(s, match, 'run { ' + mark("deviceKeyBegin") + '; ' + match + '.also { ' + mark("deviceKeyEnd") + ' } }')
    match = '        migratedIndex\n        return tag(owner)'
    s = edit(s, match, '        ' + mark("migrationBegin") + '\n        migratedIndex\n        ' + mark("migrationEnd") + '\n        return tag(owner)')
match = "private suspend fun storedReaderPage(key: ThreadPageDownloadKey, localImages: Boolean): ThreadPage? = withContext(Dispatchers.IO) {"
s = edit(s, match, match + '\n        ' + mark("pageIO"))
match = "localPage(snapshot, item.key, storage, item)"
s = edit(s, match, match + '.also { ' + mark("localPageReady") + ' }')
first_id = hashlib.sha256(b"https://reader.invalid/marker-1.png").hexdigest()
condition = f'if (ref.sourceId == "{first_id}") '
match = "override suspend fun openArchivedImage(uri: String): okio.Source = withContext(Dispatchers.IO) {\n        val ref = requireNotNull(ArchivedImage.parse(uri))"
s = edit(s, match, match + '\n        ' + condition + mark("imageIO"))
s, count = re.subn(r'(library\.openImage\(storage, [^\n]+, digest\)\?\.let \{) return@withLock it \}',
                   r'\1 ' + condition + mark("imageSourceReady") + '; return@withLock it }', s)
assert count == 1
repo.write_text(s, encoding="utf8")
