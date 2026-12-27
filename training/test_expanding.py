import unittest
from expanding_common import components, metrics, select_threshold, verify_split, gap_windows
import numpy as np

class Expanding(unittest.TestCase):
    def test_transitive_groups_and_quarantine(self):
        g=components(["same","same","other","unrelated"],["A","B","B","C"])
        self.assertEqual(g[0],g[2])
        self.assertNotEqual(g[0],g[3])
        with self.assertRaises(ValueError):verify_split([0],[2],g)
    def test_near_and_exact(self):
        x="abcdefghijklmnopqrstuvw" * 2
        self.assertEqual(components([x,x+"!"],[1,2]),[0,0])
        self.assertEqual(components(["a","b"],[1,2]),[0,1])
    def test_gap_and_causality(self):
        dates=np.array([0,2,4,6,8,10,11,13,15])
        folds=list(gap_windows(dates,[6,10,16],2))
        self.assertEqual(folds[0][0].tolist(),[0,1])
        self.assertEqual(folds[0][1].tolist(),[3,4])
        self.assertEqual(folds[1][0].tolist(),[0,1,2,3])
        self.assertEqual(folds[1][1].tolist(),[5,6,7,8])
    def test_threshold_honors_false_positive_budget(self):
        y=np.array([0,0,1,1])
        p=np.array([.3,.6,.5,.8])
        t=select_threshold(y,p)
        self.assertTrue(.6<t<=.8)
        m=metrics(y,p,t)
        self.assertEqual((m["tn"],m["fp"],m["fn"],m["tp"]),(2,0,1,1))
    def test_single_class_not_zero_fpr(self):
        self.assertIsNone(metrics(np.ones(3),np.ones(3),.5)["fpr"])

if __name__=="__main__": unittest.main()
