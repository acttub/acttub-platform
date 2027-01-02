# Consent to Script Splitting (Optional)

This consent is **optional**. Without it, you can still use script reading with the sample script. To paste your own script or add one from a file, this consent is required.

## 1. What You Are Consenting To
When you paste a script or add one from a file, the **script text** is sent through our server to OpenAI's AI service (OpenAI API) so it can be split into characters, lines, and stage directions. To correct the split result, part of the script text is also sent to an AI decision model reached through OpenRouter (OpenRouter API). To find and fix the cause of a wrong split, the script text sent to the AI models and the split result are recorded in Langfuse Cloud, and we also use these records to understand the usage and cost of script splitting. If you add a file, we keep the **original file** in our storage.

## 2. What Is Sent and What Is Kept
- Sent to OpenAI: the script text (for a file, the text extracted from it). A long script is sent in several parts, each with the list of character names in that script.
- Sent to OpenRouter: the text of the line being checked and the lines around it, and the list of character names in that script. When splitting lines without character names, the beginning of the script (up to 3,000 characters) is sent to check that it is spoken text.
- Recorded in Langfuse Cloud: the script text sent to OpenAI and the split result, the feature name and model name, the amount of text processed and its cost, the time of the call and how long it took, whether it succeeded (and the type of error if it failed), how it was processed, whether you have a Pro subscription, the member identification number, and the script splitting job number. For the correction step, only a summary such as the number of questions and the numbers and character names of the changed lines are recorded, without the script text.
- Kept in our storage: the original file, if you added one

We do not send anything that identifies you, such as your name or email, to OpenAI or OpenRouter. Langfuse records include the member identification number, but not your name or email. We send requests with the setting that tells OpenAI not to store them.

## 3. Purpose
To split the script into characters, lines, and stage directions and save it for script reading. The original file is kept so the script can be read again when needed, and an original file that could not be read or split is kept to find and fix the cause of that failure. Langfuse records are used to find and fix the cause of a wrong split, and to understand the usage and cost of script splitting by whether members have a Pro subscription. Nothing else.

## 4. Processors and Overseas Transfer
- Processor: OpenAI (OpenAI API) for script splitting
- Processor: OpenRouter, Inc. (OpenRouter API) for correcting the split result
- Processor: ClickHouse, Inc. (Langfuse Cloud) for storing AI call records
- Processor: Cloudflare, Inc. (Cloudflare R2) for storing original files
- Destination: overseas servers operated by each processor (Langfuse Cloud in Tokyo, Japan)
- When and how: over an encrypted network each time you add a script
- See the Privacy Policy for the full list of processors and overseas transfers.

## 5. Retention
- A split script is kept until you delete it or withdraw from the service.
- Langfuse Cloud records are kept until the Company stops using Langfuse Cloud, and are all deleted when it does. They are not deleted automatically when you delete the script or withdraw.
- An original file is kept with the script made from it and is deleted together when you delete that script or withdraw. Among original files that did not become a script, a file that could not be read or split is kept for one year to find and fix the cause and is then deleted; other original files (duplicates and so on) are deleted after one day. If you withdraw this consent or withdraw from the service, kept files are deleted too.

## 6. Changing Your Consent
You can withdraw at any time from the consent list in Settings. After you withdraw, you cannot add new scripts. Scripts already saved stay; delete a script to remove it.

## 7. Right to Refuse
You may refuse this consent. If you refuse, you cannot paste your own script or add one from a file, and you can use script reading only with the sample script. No other feature is affected.

## 8. Contact
- Operator: Acttub
- Contact: acttub0527@gmail.com

**Revision History**
- **v6** — Changed the retention period of Langfuse Cloud records in Section 5 from up to 30 days to until the Company stops using Langfuse Cloud. No new information is collected or sent.
- **v5** — Added to Sections 1–3 that Langfuse Cloud records now include whether you have a Pro subscription, and that we use these records to understand the usage and cost of script splitting by Pro subscription. Section 2 also lists items that were already recorded but not stated (the feature name and model name, the amount of text processed and its cost, the time of the call and how long it took, whether it succeeded, and how it was processed).
- **v4** — Added to Sections 1–5 that, to find the cause of a wrong split, the script text sent to the AI models and the split result are recorded with the member identification number in Langfuse Cloud (ClickHouse, Inc., Japan) for up to 30 days. Changed the processor storing original files from Amazon Web Services (AWS) to Cloudflare, Inc. (Cloudflare R2).
