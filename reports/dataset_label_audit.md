\# CyberSOS – Dataset Label Quality Audit



\## 1. Objective

To manually inspect false positive and false negative predictions and identify possible dataset label inconsistencies.



\## 2. False Negative Audit

\- Samples inspected: 14

\- Observations:

&#x20; - Suspicious links and impersonation messages were missed.

&#x20; - Promotional spam was sometimes classified as legitimate.

&#x20; - Some messages require additional context.



\## 3. False Positive Audit

\- Samples inspected: 7

\- Preliminary observations:

&#x20; - 4 likely suspicious messages.

&#x20; - 2 likely legitimate messages.

&#x20; - 1 uncertain message.

\- Some messages labelled legitimate may have questionable labels.



\## 4. Key Findings

1\. Dataset labels may contain inconsistencies.

2\. General promotional spam and fraudulent messages are different categories.

3\. Suspicious links and impersonation patterns need further investigation.

4\. Model errors cannot automatically be treated as dataset labelling errors.



\## 5. Conclusion

The initial audit indicates possible label-quality issues. Original dataset labels and test results will remain unchanged. Further source verification and a separate reviewed dataset are required before modifying labels or retraining the model.

