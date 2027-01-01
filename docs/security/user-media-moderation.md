# User image moderation

## Upload controls

- Receipts accept JPEG, PNG, and PDF. Profile photos accept JPEG and PNG, up to 2 MiB. The filename must end in `.jpg`, `.jpeg`, `.png`, or `.pdf` as appropriate for the declared MIME type. The actual file signature is also checked so an executable cannot masquerade as an image or PDF.
- JPEG and PNG images are analyzed with Amazon Rekognition before the backend records or serves them. Images are rejected for explicit nudity, suggestive content, violence, visually disturbing content, or obscene gestures when the confidence score is at least 60%.
- Profile photos are scanned before replacing the saved photo. For S3 presigned uploads, the object stays private and is not marked `UPLOADED` until `completeUpload` validates its signature and Rekognition approves it. If the image is rejected, the object is deleted and the record is marked `FAILED`.
- If Rekognition is unavailable, the request fails closed: the content is not published or marked ready. WebP is not accepted because Rekognition cannot moderate it directly; clients must send JPEG or PNG.

## Receipt validation

Textract remains the document classifier for the receipt flow. If it finds no receipt signals (merchant, total, date, subtotal, tax, or identifier), the job is marked `FAILED` and is not presented as a transaction draft.

PDFs receive signature validation and receipt-signal checks through Textract, but Rekognition `DetectModerationLabels` does not support PDF. A PDF that contains receipt fields therefore does not receive visual nudity or violence analysis page by page. The strict extension list blocks active or unsupported formats, but it does not replace visual moderation of a PDF's contents.

## Permissions and configuration

The ECS task requires `rekognition:DetectModerationLabels`; access is limited to that operation. S3 remains private, and Rekognition receives the object reference only after an authenticated upload under the user's path. Responses to clients are generic and do not return sensitive labels.
