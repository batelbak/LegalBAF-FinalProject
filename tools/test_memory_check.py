import unittest

from memory_check import name_in_facts, named


class Names(unittest.TestCase):
    def test_a_name_needs_the_applicant_and_the_country(self):
        self.assertTrue(named({"caseName": "Balsyte-Lideikiene v. Lithuania"}, "Balsytė-Lideikienė v. Lithuania"))
        self.assertFalse(named({"caseName": "Verlagsgruppe News GmbH v. Austria"}, "Standard Verlags GmbH v. Austria"))
        self.assertFalse(named({"caseName": "Reznik v. Ukraine"}, "Reznik v. Russia"))
        self.assertFalse(named({"caseName": ""}, "Reznik v. Russia"))

    def test_the_facts_can_give_the_name_away(self):
        self.assertTrue(name_in_facts("Karhuvaara and Iltalehti v. Finland", "Ms Karhuvaara was the editor."))
        self.assertFalse(name_in_facts("Makarenko v. Russia", "The applicant was born in 1949."))


if __name__ == "__main__":
    unittest.main()
