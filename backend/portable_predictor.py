import json
import math
import re
from collections import Counter
from pathlib import Path


class PortablePredictor:
    def __init__(self, model_path):
        path = Path(model_path)

        with path.open("r", encoding="utf-8") as f:
            self.data = json.load(f)

        if self.data["format_version"] != 1:
            raise ValueError("Unsupported model format")

        if self.data["model_type"] != "binary_logistic_regression":
            raise ValueError("Unsupported model type")

        if self.data["classes"] != ["ham", "spam"]:
            raise ValueError("Unexpected model classes")

        self.vocabulary = self.data["vocabulary"]
        self.idf = self.data["idf"]
        self.coef = self.data["coef"]
        self.intercept = self.data["intercept"]
        self.min_n, self.max_n = self.data["ngram_range"]

        if len(self.idf) != len(self.coef):
            raise ValueError("Invalid model dimensions")

    def predict(self, message):
        if not isinstance(message, str):
            raise ValueError("Message must be a string")

        text = message.lower() if self.data["lowercase"] else message
        text = re.sub(r"\s\s+", " ", text)

        counts = Counter()

        for n in range(self.min_n, self.max_n + 1):
            for start in range(len(text) - n + 1):
                token = text[start:start + n]
                index = self.vocabulary.get(token)

                if index is not None:
                    counts[index] += 1

        weighted = {
            index: (1.0 + math.log(count)) * self.idf[index]
            for index, count in counts.items()
        }

        norm = math.sqrt(sum(v * v for v in weighted.values()))
        score = self.intercept

        if norm:
            score += sum(
                (value / norm) * self.coef[index]
                for index, value in weighted.items()
            )

        if score >= 0:
            spam_score = 1.0 / (1.0 + math.exp(-score))
        else:
            exp_score = math.exp(score)
            spam_score = exp_score / (1.0 + exp_score)

        label = "spam" if score > 0 else "ham"

        return {
            "label": label,
            "spam_score": round(spam_score, 6),
            "ham_score": round(1.0 - spam_score, 6),
            "matched_features": len(counts),
            "model": "sms-char-tfidf-v1"
        }