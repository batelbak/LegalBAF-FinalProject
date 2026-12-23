"""Show the two scores of a run next to each other. They are never added up or averaged.

    python tools/two_scores.py data/local/ollama-gpt-oss-20b --grading data/model-score/gradings/run-1234abcd.json

The model score comes from the 16 cases in data/model-score, the accuracy score from the 100 in
data/hudoc-sample. The two sets share no case, and neither script reads what the other one uses.
"""
import argparse
import pathlib

import accuracy_score
import model_score


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("results", type=pathlib.Path)
    parser.add_argument("--grading", type=pathlib.Path, nargs="+")
    parser.add_argument("--verdicts", help="graphs (default), simulations, or a CSV file with id,predicted", default="graphs")
    args = parser.parse_args()
    if args.grading:
        print(model_score.report(args.results, model_score.merge([model_score.read(g) for g in args.grading]),
                                 model_score.analyses()))
    else:
        print("MODEL SCORE     not graded yet")
    print()
    verdicts = args.results / args.verdicts if args.verdicts in ("graphs", "simulations") else args.verdicts
    truth = accuracy_score.load_truth()
    print(accuracy_score.report(accuracy_score.score(accuracy_score.load_verdicts(verdicts), truth),
                                accuracy_score.close_calls(verdicts, truth)))


if __name__ == "__main__":
    main()
