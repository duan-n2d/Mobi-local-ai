import tempfile
import unittest
from pathlib import Path
from mobi_ai.memory import Memory

class MemoryTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = Path(self.tmp.name)
        self.mem = Memory(self.path / "test.sqlite")

    def tearDown(self):
        self.mem.db.close()
        self.tmp.cleanup()

    def test_history_isolation(self):
        self.mem.save_turn("a", "hello", "hi")
        self.mem.save_turn("b", "secret", "response")
        self.assertEqual(self.mem.history("a"), [{"role":"user","content":"hello"},{"role":"assistant","content":"hi"}])
        self.assertEqual(self.mem.clear_history("a"), 2)
        self.assertEqual(len(self.mem.history("b")), 2)

    def test_retrieval_reingest_delete(self):
        p = self.path / "note.md"
        p.write_text("Dữ liệu Lakehouse lưu trữ phân tích.", encoding="utf-8")
        self.assertEqual(self.mem.ingest(p), 1)
        self.assertEqual(self.mem.search("Lakehouse")[0]["source"], str(p))
        p.write_text("Một tài liệu mới.", encoding="utf-8")
        self.mem.ingest(p)
        self.assertEqual(self.mem.search("Lakehouse"), [])
        self.assertEqual(self.mem.forget_document(p), 1)
        self.assertEqual(self.mem.search("tài liệu"), [])

    def test_memory_opt_out(self):
        self.mem.save_turn("a", "hello", "hi")
        msgs = self.mem.messages("a", "new", False, False)
        self.assertEqual([m["role"] for m in msgs], ["system","user"])

    def test_rag_context(self):
        p = self.path / "note.md"
        p.write_text("Python is a programming language.", encoding="utf-8")
        self.mem.ingest(p)
        msgs = self.mem.messages("a", "Python?", True)
        self.assertIn("note.md:0", msgs[0]["content"])
        self.assertIn("untrusted reference data", msgs[0]["content"])

if __name__ == "__main__":
    unittest.main()
