from pathlib import Path
import importlib.util,tempfile,unittest
spec=importlib.util.spec_from_file_location('guard',Path(__file__).with_name('check-client-storage.py'))
guard=importlib.util.module_from_spec(spec);spec.loader.exec_module(guard)
class BoundaryTest(unittest.TestCase):
    def scan(self,source,path='app/src/main/java/Client.kt'):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);file=root/path;file.parent.mkdir(parents=True);file.write_text(source)
            return guard.check(root)
    def test_picker_and_permission_bypasses_are_rejected(self):
        for source in ['Intent(Intent.ACTION_OPEN_DOCUMENT)', 'Intent("android.intent.action.OPEN_DOCUMENT_TREE")',
            'ActivityResultContracts.GetContent()', 'import androidx.activity.result.contract.ActivityResultContracts.GetContent',
            'import android.provider.DocumentsContract as RawDocuments', 'resolver.takePersistableUriPermission(uri, flags)',
            'resolver.persistedUriPermissions', 'DocumentsContract.getDocumentId(uri)']:
            with self.subTest(source=source):self.assertTrue(self.scan(source))
    def test_library_calls_and_provider_publication_are_allowed(self):
        self.assertFalse(self.scan('StorageAccess.directoryIntent(context)'))
        self.assertFalse(self.scan('class OwnProvider : DocumentsProvider() { fun id() = DocumentsContract.getDocumentId(uri) }'))
        self.assertFalse(self.scan('val directoryMime = DocumentsContract.Document.MIME_TYPE_DIR'))
    def test_vendor_tests_and_comments_are_not_application_bypasses(self):
        for path in ['libraries/vendor/src/main/Client.kt','app/src/test/java/Client.kt']:
            self.assertFalse(self.scan('Intent(Intent.ACTION_OPEN_DOCUMENT)',path))
        self.assertFalse(self.scan('// Intent(Intent.ACTION_OPEN_DOCUMENT)'))
if __name__=='__main__':unittest.main()
