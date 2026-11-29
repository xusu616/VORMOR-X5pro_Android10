# 拼接测试素材

这两份 gzip 文件是程序绘制的 8 位灰度文字，不是设备照片或用户扫描记录。

- `line-gray.gz`：1500×288，文字为 `Hello scanner. Translate this printed sentence into Chinese. Keep sliding slowly.`；SansSerif 24，开启文字抗锯齿，坐标 (18, 151)。
- `word-gray.gz`：700×288，文字为 `Hello`；SansSerif 32，不开启文字抗锯齿，坐标 (30, 154)。

白底黑字，使用 JVM 的 `BufferedImage.TYPE_BYTE_GRAY` 和 `Graphics2D.drawString` 绘制后，按逐行像素顺序保存并 gzip 压缩。不同主机的 SansSerif 字体映射可能改变像素，所以回归测试使用这份固定素材；它们用于测试微小横移匹配与短词后的空白歧义。
