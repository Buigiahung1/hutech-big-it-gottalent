import unittest
from sms_robust import clean, augment, forms

class Robust(unittest.TestCase):
    def test_normalization_precedes_url_mask(self):
        self.assertEqual(clean("Chuyển khoản https://example.invalid"),
                         clean("Chuy\u200bển kh\u2060oản ht\u200dtps://example.invalid"))
    def test_blank_not_classified(self):
        self.assertEqual(clean("\ufeff\u2060"),"")
    def test_no_cross_boundary(self):
        text=["Thư viện mở cửa lúc 9 giờ. "*12,"Thư viện mở cửa lúc 9 giờ. "*12+"!"]
        fit=[clean(t) for t in text]
        variants=augment(fit[0])
        self.assertTrue(variants)
        blocked=set().union(*(forms(t) for t in variants))
        self.assertEqual(augment(fit[0],blocked),[])
        self.assertFalse(augment(fit[0],forms(fit[0]))==[])
    def test_whitespace_and_accent(self):
        self.assertEqual(clean("Xin   chào"),"xin chào")
        self.assertNotEqual(clean("không chuyển"),clean("chuyển"))

if __name__=='__main__':unittest.main()
