"""Run from the project root with python3 -m unittest discover -s tools."""
import unittest
from unittest.mock import patch

import media_queue
import wikidata


class MediaTest(unittest.TestCase):
    def test_only_unique_links(self):
        with patch('builtins.print'):
            result = wikidata.resolve({1: {1}, 2: {2}, 3: {2}, 4: {4}, 5: {5}, 6: {6}},
                                      {1: {11}, 2: {22}, 3: {33}, 4: {44, 45}, 5: {55}, 6: {55}})
        self.assertEqual({1: (11, 1)}, result)

    def test_queue_rejects_conflicting_metadata(self):
        row = ('Q1', 'tt1234567', 'series', 50, 2026)
        doc = dict(id=123, externalId=dict(imdb=row[1], tmdb=50), year=2026, isSeries=True)
        def propose(*docs):
            return list(media_queue.suggestions([row], docs))
        self.assertEqual([(*row, 123)], propose(doc))
        self.assertEqual([], propose(doc, dict(doc, id=124)))
        self.assertEqual([], propose(dict(doc, year=2025)))
        self.assertEqual([], propose(dict(doc, isSeries=False)))
        self.assertEqual([], propose(dict(doc, externalId={'imdb': row[1], 'tmdb': 51})))

    def test_skip_items_with_multiple_ids(self):
        def item(tid):
            return {k: {'value': v} for k, v in dict(item='http://www.wikidata.org/entity/Q1',
                    date='2026-12-24', kind='movie', tmdb=tid, imdb='tt1234567').items()}
        data = {'results': {'bindings': [item('5'), item('6')]}}
        self.assertEqual([], media_queue.candidates(data))
